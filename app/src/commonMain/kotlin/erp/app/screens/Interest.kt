package erp.app.screens

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppState
import erp.app.ui.*
import erp.core.analysis.INTEREST_TAX_RATE
import erp.core.analysis.PayoffResult
import erp.core.analysis.PayoffSimulator
import erp.core.analysis.summary
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.storageKey
import kotlin.math.roundToLong

@Composable
fun InterestScreen(state: AppState) {
    val cards = state.latest
    val s = cards.summary()
    ScreenScaffold(erp.app.Screen.INTEREST.title) {
        ResponsiveRow(compactColumns = 2) {
            Kpi(tr("Bu dönem faiz", "Interest this period"), s.totalInterest, Modifier.cell(), valueColor = Semantic.danger, icon = Ico.Percent, accent = Semantic.danger)
            Kpi(tr("Faiz vergileri (KKDF + BSMV)", "Interest taxes (KKDF + BSMV)"), s.totalTaxes, Modifier.cell(), valueColor = Semantic.danger, icon = Ico.Building, accent = Semantic.danger,
                hint = tr("Faizin üzerine %15 KKDF + %15 BSMV", "15% KKDF + 15% BSMV on top of interest"))
            Kpi(tr("Toplam maliyet", "Total cost"), s.costOfCredit, Modifier.cell(), valueColor = Semantic.danger, icon = Ico.Alert, accent = Semantic.danger,
                hint = tr("Harcamalarınızın %${erp.core.text.TrText.possessive(pct(s.costOfCredit, s.totalPurchases))} kadar", "${pct(s.costOfCredit, s.totalPurchases)}% of your spending"))
            Kpi(tr("Yıllık tahmini", "Yearly estimate"), s.annualizedCost, Modifier.cell(), icon = Ico.Calendar, accent = Semantic.warning, hint = if (s.totalFees.isZero) tr("Bu dönemin 12 katı (kaba tahmin)", "12 × this period (rough estimate)")
                else tr("Faiz ve vergi ×12, ücretler bir kez (kaba tahmin)", "Interest and tax ×12, fees once (rough estimate)"))
        }
        Spacer(Modifier.height(24.dp))
        SectionTitle(tr("Ekstre hesabı", "Statement math"), icon = Ico.Receipt)
        ResponsiveRow {
            cards.forEach { FormulaPanel(it, Modifier.cell()) }
        }
        Spacer(Modifier.height(24.dp))
        PayoffPanel(cards)
    }
}

private fun pct(part: Money, whole: Money) = if (whole.minor <= 0) "0" else
    ((part.minor * 1000.0 / whole.minor).roundToLong() / 10.0).toString().replace('.', ',')

@Composable
private fun FormulaPanel(c: CardStatement, modifier: Modifier) {
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Ico.Card, c.bank.gradient[1], 32.dp); Spacer(Modifier.width(10.dp))
            Text("${c.bank.displayName} •${c.cardLast4}", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        KeyValue(tr("Önceki ekstre borcu", "Previous balance"), c.previousBalance.fmt())
        KeyValue(tr("− Ödemeler", "− Payments"), displayAmount(c.payments), valueColor = Semantic.positive)
        if (!c.refunds.isZero) KeyValue(tr("− İadeler", "− Refunds"), displayAmount(c.refunds), valueColor = Semantic.positive)
        KeyValue(tr("+ Harcamalar", "+ Purchases"), c.purchases.fmt())
        KeyValue(tr("+ Faiz", "+ Interest"), c.interest.fmt(), valueColor = Semantic.danger)
        KeyValue(tr("+ KKDF + BSMV", "+ KKDF + BSMV"), c.taxes.fmt(), valueColor = Semantic.danger)
        if (!c.fees.isZero) KeyValue(tr("+ Kart ücretleri", "+ Card fees"), c.fees.fmt(), valueColor = Semantic.danger)
        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outline)
        KeyValue(tr("= Ekstre borcu", "= Statement balance"), c.totalDebt.fmt(), bold = true)
        if (c.reconciles) Pill(tr("Satırlar ekstre toplamıyla birebir tutuyor", "Lines match the statement total exactly"), Semantic.positive, Ico.Check)
        else Text(tr("Hesaplanan: ${c.computedDebt.fmt()}", "Calculated: ${c.computedDebt.fmt()}"), style = MaterialTheme.typography.bodySmall, color = Semantic.warning)
        c.rates?.let { r ->
            Spacer(Modifier.height(12.dp))
            Text(tr("Aylık oranlar", "Monthly rates"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyValue(tr("Alışveriş (akdi)", "Purchases (contractual)"), tr("%${fmt(r.purchaseMonthly)}  ·  yıllık %${fmt(r.purchaseMonthly * 12)}", "${fmt(r.purchaseMonthly)}%  ·  yearly ${fmt(r.purchaseMonthly * 12)}%"))
            KeyValue(tr("Gecikme", "Late"), erp.core.text.percentText(fmt(r.purchaseLateMonthly)))
            KeyValue(tr("Nakit avans", "Cash advance"), erp.core.text.percentText(fmt(r.cashAdvanceMonthly)))
        }
    }
}

private fun fmt(d: Double) = ((d * 100).roundToLong() / 100.0).toString().replace('.', ',')

@Composable
private fun PayoffPanel(cards: List<CardStatement>) {
    var selected by remember { mutableStateOf<String?>(null) }
    // Kart listesi değişince (ekstre silindi / yenisi geldi) eski nesneye takılı kalma: kimliğe göre bul
    val card = cards.firstOrNull { it.storageKey() == selected } ?: cards.maxByOrNull { it.totalDebt } ?: return
    val rate = card.rates?.purchaseMonthly ?: 3.25
    val minRate = card.minimumPaymentRatePercent ?: 20.0
    // Kaydırıcı aralığı: borç sıfır / alacaklı ya da asgari ödeme borçtan büyükse başlangıç bitişi geçmesin (çökerdi)
    val maxPay = card.totalDebt.minor.toFloat().coerceAtLeast(200f)
    val minPay = (card.minimumPayment.minor.toFloat() / 4).coerceIn(100f, maxPay)
    // Kaydırıcıların durumu değerin tek kaynağı (durum tabanlı Slider)
    val paymentState = remember(card) { SliderState(card.minimumPayment.minor.toFloat().coerceIn(minPay, maxPay), 0, minPay..maxPay) }
    val spendState = remember(card) { SliderState(0f, 0, 0f..(card.purchases.minor.toFloat().coerceAtLeast(card.totalDebt.minor / 2f)).coerceAtLeast(1000f)) }
    val payment = paymentState.value
    val spend = spendState.value
    val cashRate = card.rates?.cashAdvanceMonthly ?: rate
    // Nakit avans kısmı daha yüksek faizle işler; ekstredeki nakit avans işlemleri kadar (borçtan fazla olamaz).
    val cash = Money(card.transactions.filter { it.type == erp.core.model.TxType.CASH_ADVANCE }.sumOf { it.amount.minor }.coerceIn(0, card.totalDebt.minor.coerceAtLeast(0)))
    val debt = PayoffSimulator.Debt(card.totalDebt - cash, rate, cash, cashRate, Money(spend.roundToLong()))

    Panel {
        SectionTitle(tr("Borç kapatma simülasyonu", "Payoff simulation"), icon = Ico.Sparkle)
        Text(
            tr("Kartın aylık akdi faizi (%${fmt(rate)}) ve faiz vergileri (%${(INTEREST_TAX_RATE * 100).toInt()}) ile hesaplanır.", "Calculated with the card's monthly contractual rate (${fmt(rate)}%) and interest taxes (${(INTEREST_TAX_RATE * 100).toInt()}%).") +
                (if (cash.minor > 0) tr(" Nakit avans (${cash.fmt()}) %${fmt(cashRate)} ile işler; ödemeler önce ona sayılır.", " Cash advance (${cash.fmt()}) accrues at ${fmt(cashRate)}%; payments go to it first.") else "") +
                tr(" Aşağıdan her ay yapmaya devam edeceğiniz yeni harcamayı da ekleyebilirsiniz.", " Below you can also add new spending you will keep making each month."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEach { c ->
                FilterChip(c.storageKey() == card.storageKey(), { selected = c.storageKey() }, label = { Text("${c.bank.displayName} •${c.cardLast4}") }, leadingIcon = { Dot(c.bank.gradient[1]) })
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(tr("Her ay ödenecek tutar: ${Money(payment.roundToLong()).fmt()}", "Monthly payment: ${Money(payment.roundToLong()).fmt()}"), fontWeight = FontWeight.Medium)
        Slider(paymentState, onValueChange = { paymentState.value = it })
        Text(tr("Her ay yeni harcama: ${Money(spend.roundToLong()).fmt()}", "New spending each month: ${Money(spend.roundToLong()).fmt()}"), fontWeight = FontWeight.Medium)
        Slider(spendState, onValueChange = { spendState.value = it })
        Spacer(Modifier.height(8.dp))
        val fixed = PayoffSimulator.fixedPayment(debt, Money(payment.roundToLong()))
        val minOnly = PayoffSimulator.minimumOnly(debt, minRate)
        ResponsiveRow(compactSpacing = 10.dp) {
            ScenarioBox(tr("Sabit ${Money(payment.roundToLong()).fmt()} öderseniz", "Paying a fixed ${Money(payment.roundToLong()).fmt()}"), fixed, Modifier.cell())
            ScenarioBox(tr("Sadece asgari öderseniz (%${fmt(minRate)})", "Paying only the minimum (${fmt(minRate)}%)"), minOnly, Modifier.cell())
            ScenarioBox(tr("Ekstrenin tamamını öderseniz", "Paying the full balance"), PayoffResult(1, Money.ZERO, card.totalDebt, true), Modifier.cell())
        }
    }
}

@Composable
private fun ScenarioBox(title: String, r: PayoffResult, modifier: Modifier) {
    Panel(modifier, padding = 16.dp) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        if (!r.paidOff) {
            Text(tr("Borç bitmiyor", "Debt never ends"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Semantic.danger)
            Text(tr("Ödeme, işleyen faizi karşılamıyor", "Payment doesn't cover the interest"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(monthsLabel(r.months), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            KeyValue(tr("Toplam faiz + vergi", "Total interest + tax"), r.totalInterest.fmt(), valueColor = if (r.totalInterest.isZero) Semantic.positive else Semantic.danger)
            KeyValue(tr("Toplam ödeme", "Total paid"), r.totalPaid.fmt())
        }
    }
}

private fun monthsLabel(m: Int) = when {
    m < 12 -> tr("$m ay", "$m mo")
    m % 12 == 0 -> tr("${m / 12} yıl", "${m / 12} yr")
    else -> tr("${m / 12} yıl ${m % 12} ay", "${m / 12} yr ${m % 12} mo")
}
