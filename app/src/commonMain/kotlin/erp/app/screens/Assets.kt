package erp.app.screens

import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppState
import erp.app.AssetsPage
import erp.app.Dialog
import erp.app.ui.*
import erp.core.budget.*
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.text.percentText
import erp.core.text.tr
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlin.math.roundToInt

/**
 * Varlıklarım: üstte net varlık özeti, altında Hesaplar · Yatırımlar · Nakit · Satılacaklar sekmeleri.
 * Uygulama bankaya bağlanmaz; bakiye ve fiyatlar elle güncellenir.
 */
@Composable
fun AssetsScreen(state: AppState) {
    val nw = remember(state.language, state.data, state.statementRevision) { state.netWorth() }
    LaunchedEffect(nw) { state.recordNetWorth() }
    val page = state.assetsPage

    ScreenScaffold(erp.app.Screen.ASSETS.title, tr("Bakiyeler ve fiyatlar elle güncellenir; veriler yalnızca bu cihazda", "Balances and prices are updated by hand; data stays on this device"), actions = {
        when (page) {
            AssetsPage.ACCOUNTS -> {
                ActionChip(Ico.Plus, tr("Hesap ekle", "Add account"), { state.dialog = Dialog.AccountForm(null) }, filled = true)
                if (state.data.accounts.isNotEmpty()) ActionChip(Ico.Refresh, tr("Bakiyeleri güncelle", "Update balances"), { state.dialog = Dialog.Balances })
            }
            AssetsPage.INVESTMENTS -> ActionChip(Ico.Plus, tr("Yatırım ekle", "Add investment"), { state.dialog = Dialog.HoldingForm(null) }, filled = true)
            AssetsPage.CASH -> {
                ActionChip(Ico.ArrowUp, tr("Harcama", "Spend"), { state.dialog = Dialog.CashForm(CashKind.SPEND) }, filled = true)
                ActionChip(Ico.ArrowDown, tr("Para ekle", "Add money"), { state.dialog = Dialog.CashForm(CashKind.IN) }, Semantic.positive)
                ActionChip(Ico.Check, tr("Sayım yap", "Count"), { state.dialog = Dialog.CashForm(CashKind.ADJUST) })
            }
            AssetsPage.SALES -> ActionChip(Ico.Plus, tr("Eşya ekle", "Add item"), { state.dialog = Dialog.SaleForm(null) }, filled = true)
        }
    }) {
        NetWorthHero(state, nw)
        Spacer(Modifier.height(16.dp))
        AssetTabs(state, page)
        Spacer(Modifier.height(16.dp))
        when (page) {
            AssetsPage.ACCOUNTS -> AccountsPage(state)
            AssetsPage.INVESTMENTS -> InvestmentsPage(state)
            AssetsPage.CASH -> CashPage(state)
            AssetsPage.SALES -> SalesPage(state)
        }
        if (state.data.netWorthHistory.size >= 2 || state.hasAssets) {
            Spacer(Modifier.height(16.dp))
            ResponsiveRow {
                EmergencyPanel(state, nw, Modifier.cell())
                if (state.data.netWorthHistory.size >= 2) HistoryPanel(state, Modifier.cell(1.4f))
            }
        }
    }
}

// ---------------------------------------------------------------- Özet

@Composable
private fun NetWorthHero(state: AppState, nw: NetWorth) {
    val t = rememberLoop(16000)
    val compact = LocalCompact.current
    HeroLayout(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).heroBackground(HeroGradient) { t.value }.padding(if (compact) 20.dp else 28.dp), 340.dp, compact,
        main = {
            Text(tr("Net varlığım", "My net worth"), color = Color.White.copy(alpha = 0.8f))
            AnimatedMoney(nw.net, fontSize = if (compact) 32.sp else 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(
                if (!state.hasAssets) tr("Hesaplarınızı, yatırımlarınızı ve nakdinizi ekleyin; kart borçları otomatik düşülür.",
                    "Add your accounts, investments and cash; card debt is subtracted automatically.")
                else tr("Varlıklar ${nw.assets.fmt()} · kart borcu ${nw.cardDebt.fmt()}", "Assets ${nw.assets.fmt()} · card debt ${nw.cardDebt.fmt()}"),
                color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium,
            )
            if (nw.missingRates.isNotEmpty()) Text(
                tr("Kuru girilmediği için toplama katılmadı: ", "Not counted, no rate entered: ") + nw.missingRates.joinToString { it.symbol },
                color = Color(0xFFFFD27A), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
            )
        },
        side = {
            HeroLine(tr("Hesaplar", "Accounts"), nw.accounts.fmt()) { state.assetsPage = AssetsPage.ACCOUNTS }
            HeroLine(tr("Yatırımlar", "Investments"), nw.investments.fmt()) { state.assetsPage = AssetsPage.INVESTMENTS }
            HeroLine(tr("Nakit", "Cash"), nw.cash.fmt()) { state.assetsPage = AssetsPage.CASH }
            HeroLine(tr("Satılacaklar", "For sale"), nw.forSale.fmt()) { state.assetsPage = AssetsPage.SALES }
            HeroLine(tr("Kart borcu", "Card debt"), "−" + nw.cardDebt.fmt()) { state.screen = erp.app.Screen.OVERVIEW }
        },
    )
}

@Composable
private fun HeroLine(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

/** Alt sekmeler: banka uygulamalarındaki gibi yatay kaydırılabilen hap düğmeler. */
@Composable
private fun AssetTabs(state: AppState, page: AssetsPage) {
    val d = state.data
    // Dört sekme her ekranda tek sırada eşit genişlikte görünür (kaydırma gerektirmez)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        AssetsPage.entries.forEach { p ->
            val on = p == page
            val count = when (p) {
                AssetsPage.ACCOUNTS -> d.accounts.size
                AssetsPage.INVESTMENTS -> d.holdings.size
                AssetsPage.CASH -> 0
                AssetsPage.SALES -> d.sales.count { it.status != SaleStatus.SOLD }
            }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { state.assetsPage = p }.padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val fg = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(p.icon, null, Modifier.size(18.dp), tint = fg)
                    if (count > 0) { Spacer(Modifier.width(4.dp)); Text(count.toString(), color = fg.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall) }
                }
                Spacer(Modifier.height(3.dp))
                Text(p.title, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
            }
        }
    }
}

/** Nakit ve likit hesapların kaç aylık gideri karşıladığı (acil durum fonu). */
@Composable
private fun EmergencyPanel(state: AppState, nw: NetWorth, modifier: Modifier) {
    val plan = remember(state.language, state.data, state.statementRevision) { state.monthPlan() }
    // Aylık gider: sabit giderler + bu ayki serbest harcama (henüz harcama yoksa yalnızca sabitler)
    val outgo = plan.fixed + plan.flexibleSpent
    val months = AssetPlanner.monthsCovered(nw, outgo)
    Panel(modifier) {
        SectionTitle(tr("Acil durum fonu", "Emergency fund"), icon = Ico.Shield)
        if (months == null) {
            Hint(tr("Abonelik, fatura ya da harcama girildiğinde nakit ve vadesiz paranızın kaç ay yeteceği burada görünür.",
                "Once subscriptions, bills or spending are entered, this shows how many months your cash and current accounts would last."))
        } else {
            val color = when { months >= 6 -> Semantic.positive; months >= 3 -> Semantic.warning; else -> Semantic.danger }
            Text(tr("${fmtMonths(months)} ay", "${fmtMonths(months)} months"), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = color)
            Spacer(Modifier.height(6.dp))
            Meter((months / 6.0).toFloat().coerceIn(0f, 1f), Modifier.fillMaxWidth(), color = color)
            Spacer(Modifier.height(6.dp))
            Hint(tr("Nakit + vadesiz/vadeli/birikim hesapları ${(nw.liquid + nw.cash).fmt()} · aylık gider ${outgo.fmt()}. Genelde 3–6 aylık önerilir.",
                "Cash + current/deposit/savings accounts ${(nw.liquid + nw.cash).fmt()} · monthly outgo ${outgo.fmt()}. 3–6 months is the usual advice."))
        }
    }
}

private fun fmtMonths(m: Double) = if (m >= 10) m.roundToInt().toString() else ((m * 10).roundToInt() / 10.0).toString().replace('.', if (erp.core.text.L10n.english) '.' else ',')

/** Ay sonu net varlık kayıtları: sütun grafik. */
@Composable
private fun HistoryPanel(state: AppState, modifier: Modifier) {
    val h = state.data.netWorthHistory.takeLast(12)
    val max = h.maxOf { kotlin.math.abs(it.net.minor) }.coerceAtLeast(1)
    Panel(modifier) {
        SectionTitle(tr("Net varlık geçmişi", "Net worth history"), icon = Ico.Chart)
        Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            h.forEach { s ->
                val frac = (kotlin.math.abs(s.net.minor).toFloat() / max).coerceIn(0.04f, 1f)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(frac * 0.82f).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                        .background(if (s.net.isNegative) Semantic.danger else MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.height(4.dp))
                    Text(s.month.substringAfter('-').toIntOrNull()?.let { erp.core.text.monthsShort.getOrNull(it - 1) } ?: s.month, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        val first = h.first().net; val last = h.last().net
        Hint(tr("${h.size} ayda ${(last - first).let { if (it.isNegative) "−" + it.abs().fmt() else "+" + it.fmt() }}",
            "${(last - first).let { if (it.isNegative) "−" + it.abs().fmt() else "+" + it.fmt() }} over ${h.size} months"))
    }
}

// ---------------------------------------------------------------- Hesaplar

@Composable
private fun AccountsPage(state: AppState) {
    val accounts = state.data.accounts.sortedWith(compareBy({ it.kind.ordinal }, { it.name }))
    if (accounts.isEmpty()) {
        EmptyAssets(Ico.Building, tr("Henüz hesap yok", "No accounts yet"),
            tr("Vadesiz, vadeli, birikim ve yatırım hesaplarınızı ekleyin. Bakiyeyi banka uygulamanızdan bakıp yazmanız yeterli.",
                "Add your current, deposit, savings and investment accounts. Just copy the balance from your bank app."),
            tr("Hesap ekle", "Add account")) { state.dialog = Dialog.AccountForm(null) }
        return
    }
    Panel(padding = 0.dp) {
        accounts.forEachIndexed { i, a -> key(a.id) {
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val age = a.updatedAt.daysUntil(state.today)
            HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), onClick = { state.dialog = Dialog.AccountForm(a) }) { _ ->
                IconTile(if (a.kind == AccountKind.INVESTMENT) Ico.Chart else Ico.Building, kindColor(a.kind), 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(a.bank.ifBlank { null }, a.kind.label, ageText(age)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (age > 30) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(a.balance.fmtIn(a.currency), fontWeight = FontWeight.SemiBold)
                    if (a.currency != Currency.TRY) state.toTry(a.balance, a.currency)?.let {
                        Text("≈ " + it.fmt(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        }
    }
    val foreign = accounts.map { it.currency }.filter { it != Currency.TRY }.distinct()
    if (foreign.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        RatesRow(state, foreign)
    }
    Spacer(Modifier.height(8.dp))
    Hint(tr("Bakiyesi 30 günden eski hesaplar sarı görünür. Kart ödemesi kaydederken hesap seçerseniz tutar o hesaptan düşülür.",
        "Accounts not updated for 30+ days are shown in yellow. Choose an account when recording a card payment to subtract it from that account."),
        Modifier.padding(horizontal = 6.dp))
}

private fun ageText(days: Int) = when {
    days <= 0 -> tr("bugün güncellendi", "updated today")
    days == 1 -> tr("dün güncellendi", "updated yesterday")
    else -> tr("$days gün önce güncellendi", "updated $days days ago")
}

private fun kindColor(k: AccountKind) = when (k) {
    AccountKind.CHECKING -> Color(0xFF2F5BEA)
    AccountKind.DEPOSIT -> Color(0xFF12A594)
    AccountKind.SAVINGS -> Color(0xFF30A46C)
    AccountKind.INVESTMENT -> Color(0xFF6E56CF)
    AccountKind.OTHER -> Color(0xFF8B8D98)
}

/** Döviz ve altın kurları: toplamlar bu kurlarla TL'ye çevrilir. */
@Composable
private fun RatesRow(state: AppState, currencies: List<Currency>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Hint(tr("Kur:", "Rate:"))
        currencies.forEach { c ->
            FxRateField(state, c, (if (c == Currency.XAU) "1 gr" else "1 ${c.symbol}") + " =", Modifier.width(adaptive(170.dp, 150.dp)))
        }
    }
}

/** "43,55", "3.150,25" ya da "43.55" → kur; boş ya da geçersizse null. */
internal fun parseRate(s: String): Double? {
    val t = s.trim().replace(" ", "")
    if (t.isEmpty()) return null
    val normalized = when {
        ',' in t -> t.replace(".", "").replace(',', '.')   // Türkçe: 3.150,25
        t.count { it == '.' } > 1 -> t.replace(".", "")    // 1.234.567
        else -> t                                           // 43.55
    }
    return normalized.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }
}

private fun rateText(r: Double?) = r?.toString()?.removeSuffix(".0")?.replace('.', ',') ?: ""

/**
 * Kur kutusu. Yazılan metin kutunun kendisinde tutulur: her tuşta kaydedip metni kayıtlı değerden yeniden
 * üretmek "43," yazarken kutuyu "43,0" yapıyordu. Değer yazmayı bırakınca (ya da Enter'da) kaydedilir;
 * dışarıdan gelen değişiklik (ör. geri yükleme) kutudaki metin zaten o değeri anlatmıyorsa metni yeniler.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
internal fun FxRateField(state: AppState, c: Currency, prefix: String, modifier: Modifier) {
    val saved = state.data.fxRates[c]
    var text by remember(c) { mutableStateOf(rateText(saved)) }
    fun commit(v: String) { val r = parseRate(v); if ((r == null && v.isNotBlank()) || r == state.data.fxRates[c]) return; state.setFxRate(c, r) }
    LaunchedEffect(saved) { if (parseRate(text) != saved) text = rateText(saved) }
    LaunchedEffect(c) {
        androidx.compose.runtime.snapshotFlow { text }.drop(1).debounce(600).collect { commit(it) }
    }
    // Bekleme dolmadan sayfadan çıkılırsa son yazılan da kaydedilsin
    val latest by rememberUpdatedState(text)
    DisposableEffect(c) { onDispose { commit(latest) } }
    QuickField(text, { text = it }, "? TL", prefix = prefix, modifier = modifier, onSubmit = { commit(text) })
}

@Composable
fun AccountFormDialog(state: AppState, existing: BankAccount?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var bank by remember { mutableStateOf(existing?.bank ?: "") }
    var kind by remember { mutableStateOf(existing?.kind ?: AccountKind.CHECKING) }
    var currency by remember { mutableStateOf(existing?.currency ?: Currency.TRY) }
    var balance by remember { mutableStateOf(existing?.balance?.input() ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    val amount = parseMoneyInput(balance)
    FormDialog(
        if (existing == null) tr("Hesap ekle", "Add account") else existing.name, onClose,
        onConfirm = {
            val changed = existing == null || amount != existing.balance
            state.saveAccount(
                BankAccount(existing?.id ?: newId(), name.trim(), bank.trim(), kind, currency, amount!!,
                    if (changed) state.today else existing.updatedAt, note.trim()),
                existing == null,
            )
            onClose()
        },
        confirmEnabled = name.isNotBlank() && amount != null, icon = Ico.Building,
    ) {
        FormField(tr("Hesap adı", "Account name"), name, { name = it }, Modifier.fillMaxWidth(), hint = tr("ör. Maaş hesabı", "e.g. Salary account"))
        FormField(tr("Banka (isteğe bağlı)", "Bank (optional)"), bank, { bank = it }, Modifier.fillMaxWidth())
        ChipSelector(tr("Tür", "Type"), AccountKind.entries, kind, { it.label }) { kind = it }
        ChipSelector(tr("Para birimi", "Currency"), Currency.entries, currency, { it.symbol }) { currency = it }
        FormField(if (currency == Currency.XAU) tr("Bakiye (gram)", "Balance (grams)") else tr("Bakiye (${currency.symbol})", "Balance (${currency.symbol})"),
            balance, { balance = it }, Modifier.fillMaxWidth(), error = balance.isNotEmpty() && amount == null)
        FormField(tr("Not", "Note"), note, { note = it }, Modifier.fillMaxWidth())
        if (existing != null) TextButton({ state.deleteAccount(existing); onClose() }) { Text(tr("Hesabı sil", "Delete account"), color = Semantic.danger) }
    }
}

/** Tüm bakiyeler tek ekranda: banka uygulamasına bakıp sırayla yazılır. */
@Composable
fun BalancesDialog(state: AppState, onClose: () -> Unit) {
    val accounts = state.data.accounts
    val texts = remember { mutableStateMapOf<String, String>().apply { accounts.forEach { put(it.id, it.balance.input()) } } }
    val parsed = accounts.associate { it.id to parseMoneyInput(texts[it.id] ?: "") }
    FormDialog(
        tr("Bakiyeleri güncelle", "Update balances"), onClose,
        onConfirm = {
            state.setBalances(accounts.mapNotNull { a -> parsed[a.id]?.takeIf { it != a.balance }?.let { a.id to it } }.toMap())
            onClose()
        },
        confirmEnabled = parsed.values.all { it != null }, icon = Ico.Refresh,
    ) {
        accounts.forEach { a -> key(a.id) {
            FormField("${a.name} (${a.currency.symbol})", texts[a.id] ?: "", { texts[a.id] = it }, Modifier.fillMaxWidth(),
                error = parsed[a.id] == null, hint = ageText(a.updatedAt.daysUntil(state.today)))
        }
        }
        Hint(tr("Yalnızca değişen bakiyelerin tarihi bugüne çekilir.", "Only changed balances get today's date."))
    }
}

// ---------------------------------------------------------------- Yatırımlar

@Composable
private fun InvestmentsPage(state: AppState) {
    val holdings = state.data.holdings.sortedByDescending { it.value }
    if (holdings.isEmpty()) {
        EmptyAssets(Ico.Chart, tr("Henüz yatırım yok", "No investments yet"),
            tr("Hisse, fon, altın, döviz ya da kripto ekleyin: adet, alış maliyeti ve güncel fiyatla kâr/zarar hesaplanır.",
                "Add stocks, funds, gold, currency or crypto: profit/loss is worked out from quantity, cost and current price."),
            tr("Yatırım ekle", "Add investment")) { state.dialog = Dialog.HoldingForm(null) }
        return
    }
    val value = holdings.map { it.value }.sum()
    val cost = holdings.map { it.cost }.sum()
    val profit = value - cost
    ResponsiveRow(compactColumns = 2) {
        Kpi(tr("Güncel değer", "Current value"), value, Modifier.cell(), icon = Ico.Chart)
        Kpi(tr("Maliyet", "Cost"), cost, Modifier.cell(), icon = Ico.Wallet)
        Kpi(tr("Kâr / zarar", "Profit / loss"), profit, Modifier.cell(), icon = if (profit.isNegative) Ico.ArrowDown else Ico.ArrowUp,
            accent = if (profit.isNegative) Semantic.danger else Semantic.positive, valueColor = if (profit.isNegative) Semantic.danger else Semantic.positive,
            hint = if (cost.minor > 0) percentText(pct(profit.minor.toDouble() / cost.minor)) else null)
    }
    Spacer(Modifier.height(16.dp))
    // Dağılım
    Panel {
        SectionTitle(tr("Dağılım", "Allocation"), icon = Ico.Layers)
        holdings.groupBy { it.kind }.mapValues { (_, l) -> l.map { it.value }.sum() }.entries.sortedByDescending { it.value }.forEach { (k, v) ->
            val frac = if (value.minor > 0) v.minor.toFloat() / value.minor else 0f
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k.label, Modifier.width(110.dp), style = MaterialTheme.typography.bodyMedium)
                Meter(frac, Modifier.weight(1f), color = holdingColor(k))
                Spacer(Modifier.width(10.dp))
                Text(percentText(pct(frac.toDouble())), Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Panel(padding = 0.dp) {
        holdings.forEachIndexed { i, h -> key(h.id) {
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val age = h.updatedAt.daysUntil(state.today)
            HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), onClick = { state.dialog = Dialog.HoldingForm(h) }) { _ ->
                IconTile(Ico.Chart, holdingColor(h.kind), 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(h.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${h.kind.label} · ${qty(h.quantity)} × ${h.price.fmt()}" + (if (age > 7) " · " + ageText(age) else ""),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (age > 30) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(h.value.fmt(), fontWeight = FontWeight.SemiBold)
                    val c = if (h.profit.isNegative) Semantic.danger else Semantic.positive
                    Text((if (h.profit.isNegative) "−" else "+") + h.profit.abs().fmt() + " (" + percentText(pct(kotlin.math.abs(h.profitRatio))) + ")",
                        style = MaterialTheme.typography.bodySmall, color = c)
                }
            }
        }
        }
    }
    Spacer(Modifier.height(8.dp))
    Hint(tr("Fiyatları güncellemek için yatırıma dokunun. Uygulama internete bağlanmadığı için fiyatlar otomatik gelmez.",
        "Tap an investment to update its price. The app never goes online, so prices aren't fetched automatically."), Modifier.padding(horizontal = 6.dp))
}

private fun pct(r: Double) = ((r * 1000).roundToInt() / 10.0).toString().let { if (erp.core.text.L10n.english) it else it.replace('.', ',') }
private fun qty(q: Double) = (if (q == q.toLong().toDouble()) q.toLong().toString() else q.toString()).let { if (erp.core.text.L10n.english) it else it.replace('.', ',') }

private fun holdingColor(k: HoldingKind) = when (k) {
    HoldingKind.STOCK -> Color(0xFF2F5BEA)
    HoldingKind.FUND -> Color(0xFF12A594)
    HoldingKind.GOLD -> Color(0xFFD4A017)
    HoldingKind.FX -> Color(0xFF30A46C)
    HoldingKind.CRYPTO -> Color(0xFFF76B15)
    HoldingKind.BOND -> Color(0xFF6E56CF)
    HoldingKind.OTHER -> Color(0xFF8B8D98)
}

@Composable
fun HoldingFormDialog(state: AppState, existing: Holding?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var kind by remember { mutableStateOf(existing?.kind ?: HoldingKind.STOCK) }
    var quantity by remember { mutableStateOf(existing?.quantity?.let(::qty) ?: "") }
    val shownUnitCost = remember { existing?.let { h -> if (h.quantity > 0) Money((h.cost.minor / h.quantity).roundToLong2()).input() else "" } ?: "" }
    var unitCost by remember { mutableStateOf(shownUnitCost) }
    var price by remember { mutableStateOf(existing?.price?.input() ?: "") }
    var accountId by remember { mutableStateOf(existing?.accountId) }
    val q = parseQuantityInput(quantity)
    val c = parseMoneyInput(unitCost)
    val p = parseMoneyInput(price)
    FormDialog(
        if (existing == null) tr("Yatırım ekle", "Add investment") else existing.name, onClose,
        onConfirm = {
            val priceChanged = existing == null || p != existing.price || q != existing.quantity
            state.saveHolding(
                Holding(existing?.id ?: newId(), name.trim(), kind, q!!, holdingCost(existing, q, c!!, unitCost == shownUnitCost), p!!,
                    if (priceChanged) state.today else existing.updatedAt, accountId, existing?.note ?: ""),
                existing == null,
            )
            onClose()
        },
        confirmEnabled = name.isNotBlank() && q != null && c != null && p != null, icon = Ico.Chart,
    ) {
        FormField(tr("Ad", "Name"), name, { name = it }, Modifier.fillMaxWidth(), hint = tr("ör. THYAO, Altın (gram), Para piyasası fonu", "e.g. AAPL, Gold (gram), Money market fund"))
        ChipSelector(tr("Tür", "Type"), HoldingKind.entries, kind, { it.label }) { kind = it }
        FormField(tr("Adet / miktar", "Quantity"), quantity, { quantity = it }, Modifier.fillMaxWidth(), error = quantity.isNotEmpty() && q == null)
        FormField(tr("Ortalama alış fiyatı (birim, TL)", "Average buy price (per unit, TL)"), unitCost, { unitCost = it }, Modifier.fillMaxWidth(), error = unitCost.isNotEmpty() && c == null)
        FormField(tr("Güncel fiyat (birim, TL)", "Current price (per unit, TL)"), price, { price = it }, Modifier.fillMaxWidth(), error = price.isNotEmpty() && p == null)
        if (q != null && c != null && p != null) {
            val value = Money((p.minor * q).roundToLong2()); val cost = Money((c.minor * q).roundToLong2())
            KeyValue(tr("Değer", "Value"), value.fmt(), bold = true)
            KeyValue(tr("Kâr / zarar", "Profit / loss"), (value - cost).fmt(), if ((value - cost).isNegative) Semantic.danger else Semantic.positive)
        }
        val invest = state.data.accounts.filter { it.kind == AccountKind.INVESTMENT }
        if (invest.isNotEmpty()) ChipSelector(tr("Hangi hesapta? (isteğe bağlı)", "Which account? (optional)"), listOf<String?>(null) + invest.map { it.id }, accountId,
            { id -> id?.let { i -> invest.first { it.id == i }.name } ?: tr("Belirtme", "None") }) { accountId = it }
        if (existing != null) TextButton({ state.deleteHolding(existing); onClose() }) { Text(tr("Yatırımı sil", "Delete investment"), color = Semantic.danger) }
    }
}

private fun Double.roundToLong2() = kotlin.math.round(this).toLong()

/**
 * Toplam maliyet. Birim maliyet ekranda yuvarlanarak gösterildiği için, değiştirilmediyse yuvarlanmış birimden
 * yeniden hesaplanmaz (kuruş kayması olmasın): miktar da aynıysa eski maliyet aynen, miktar değiştiyse eski
 * maliyet miktarla orantılanır.
 */
internal fun holdingCost(existing: Holding?, quantity: Double, unitCost: Money, unitCostUntouched: Boolean): Money = when {
    existing == null || !unitCostUntouched || existing.quantity <= 0 -> Money((unitCost.minor * quantity).roundToLong2())
    quantity == existing.quantity -> existing.cost
    else -> Money((existing.cost.minor * (quantity / existing.quantity)).roundToLong2())
}

// ---------------------------------------------------------------- Nakit

@Composable
private fun CashPage(state: AppState) {
    val balance = AssetPlanner.cashBalance(state.data)
    val start = BudgetPlanner.firstOfMonth(state.today)
    val end = start.plus(kotlinx.datetime.DatePeriod(months = 1))
    val monthSpend = state.data.cash.filter { it.kind == CashKind.SPEND && it.date >= start && it.date < end }.map { it.amount }.sum()
    ResponsiveRow(compactColumns = 2) {
        Kpi(tr("Cüzdanda", "In wallet"), balance, Modifier.cell(), icon = Ico.Coins, accent = Semantic.positive,
            valueColor = if (balance.isNegative) Semantic.danger else Color.Unspecified)
        Kpi(tr("Bu ay nakit harcama", "Cash spent this month"), monthSpend, Modifier.cell(), icon = Ico.ArrowUp, accent = Semantic.danger,
            hint = tr("bütçe ve istatistiğe sayılır", "counts in budget and stats"))
    }
    Spacer(Modifier.height(16.dp))
    var quick by remember { mutableStateOf("") }
    QuickField(quick, { quick = it }, tr("Hızlı harcama: \"kahve 85\", \"simit 20\"", "Quick spend: \"coffee 85\", \"bagel 20\""), leading = Ico.Plus, modifier = Modifier.fillMaxWidth(), onSubmit = {
        val e = QuickEntry.parse(quick)
        if (e == null) state.notify(tr("Ad ve tutar yazın, ör. \"kahve 85\"", "Type a name and amount, e.g. \"coffee 85\""))
        else {
            val cat = Categorizer.categorize(StatementTransaction(state.today, e.name, e.amount, TxType.PURCHASE), state.data.categoryRules)
            state.addCash(CashEntry(newId(), state.today, CashKind.SPEND, e.amount, e.name, cat))
            quick = ""
        }
    })
    Spacer(Modifier.height(16.dp))
    val entries = state.data.cash.sortedWith(compareByDescending<CashEntry> { it.date })
    if (entries.isEmpty()) {
        EmptyAssets(Ico.Coins, tr("Cüzdan boş", "Wallet is empty"),
            tr("Cüzdandaki parayı \"Sayım yap\" ile girin; sonra nakit harcamaları ekleyin. Kartla ödemediğiniz harcamalar da böylece bütçede görünür.",
                "Enter the money in your wallet with \"Count\", then add cash spending. That way spending not paid by card shows in the budget too."),
            tr("Sayım yap", "Count")) { state.dialog = Dialog.CashForm(CashKind.ADJUST) }
        return
    }
    Panel(padding = 0.dp) {
        entries.groupBy { it.date }.forEach { (date, list) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                Text(date.long(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            list.forEach { e -> key(e.id) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { hovered ->
                    val (icon, color) = when (e.kind) {
                        CashKind.SPEND -> (e.category?.icon ?: Ico.ArrowUp) to (e.category?.color ?: Semantic.danger)
                        CashKind.IN -> Ico.ArrowDown to Semantic.positive
                        CashKind.ADJUST -> Ico.Check to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    IconTile(icon, color, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.note.ifBlank { if (e.kind == CashKind.IN) tr("Para eklendi", "Money added") else tr("Nakit harcama", "Cash spending") },
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.kind == CashKind.SPEND && e.category != null) Text(e.category!!.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RowActions(hovered) { IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteCash(e) }, tint = Semantic.danger) }
                    val eff = e.effect
                    Text((if (eff.isNegative) "−" else "+") + eff.abs().fmt(), fontWeight = FontWeight.SemiBold,
                        color = if (eff.isNegative) MaterialTheme.colorScheme.onSurface else Semantic.positive)
                }
            }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
fun CashFormDialog(state: AppState, kind: CashKind, onClose: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<SpendCategory?>(null) }
    val m = parseMoneyInput(amount)
    val balance = AssetPlanner.cashBalance(state.data)
    FormDialog(
        when (kind) {
            CashKind.SPEND -> tr("Nakit harcama", "Cash spending")
            CashKind.IN -> tr("Cüzdana para ekle", "Add money to wallet")
            CashKind.ADJUST -> tr("Cüzdan sayımı", "Count wallet")
        }, onClose,
        onConfirm = {
            when (kind) {
                CashKind.ADJUST -> state.countCash(m!!)
                CashKind.SPEND -> {
                    val cat = category ?: Categorizer.categorize(StatementTransaction(state.today, note.ifBlank { "-" }, m!!, TxType.PURCHASE), state.data.categoryRules)
                    state.addCash(CashEntry(newId(), state.today, kind, m!!, note.trim(), cat))
                }
                CashKind.IN -> state.addCash(CashEntry(newId(), state.today, kind, m!!, note.trim()))
            }
            onClose()
        },
        confirmEnabled = m != null && (kind == CashKind.ADJUST || !m.isZero), icon = Ico.Coins,
    ) {
        if (kind == CashKind.ADJUST) KeyValue(tr("Uygulamadaki bakiye", "Balance in the app"), balance.fmt())
        FormField(if (kind == CashKind.ADJUST) tr("Cüzdanda sayılan tutar (TL)", "Amount counted in wallet (TL)") else tr("Tutar (TL)", "Amount (TL)"),
            amount, { amount = it }, Modifier.fillMaxWidth(), error = amount.isNotEmpty() && m == null)
        if (kind != CashKind.ADJUST) FormField(if (kind == CashKind.SPEND) tr("Ne için?", "What for?") else tr("Nereden? (ör. ATM, harçlık)", "From where? (e.g. ATM)"),
            note, { note = it }, Modifier.fillMaxWidth())
        if (kind == CashKind.SPEND) ChipSelector(tr("Kategori (boş bırakılırsa addan tahmin edilir)", "Category (guessed from the name if left empty)"),
            SpendCategory.entries.filter { it != SpendCategory.FINANCE }, category ?: SpendCategory.OTHER, { it.label }, icon = { it.icon },
            isSelected = { it == category }) { category = if (category == it) null else it }
        if (kind == CashKind.ADJUST && m != null) {
            val diff = m - balance
            if (!diff.isZero) Hint(tr("Fark ${if (diff.isNegative) "−" else "+"}${diff.abs().fmt()} olarak kaydedilir.", "The difference of ${if (diff.isNegative) "−" else "+"}${diff.abs().fmt()} will be recorded."))
        }
    }
}

// ---------------------------------------------------------------- Satılacaklar

@Composable
private fun SalesPage(state: AppState) {
    val items = state.data.sales
    if (items.isEmpty()) {
        EmptyAssets(Ico.Tag, tr("Satılacak eşya yok", "Nothing for sale"),
            tr("Satmayı düşündüğünüz eşyaları ekleyin: beklenen ve en düşük fiyat, nerede ilanda olduğu. Satılınca para hesaba, nakde ya da bir hedefe gider.",
                "Add items you plan to sell: expected and lowest price, where it's listed. Once sold, the money goes to an account, cash or a goal."),
            tr("Eşya ekle", "Add item")) { state.dialog = Dialog.SaleForm(null) }
        return
    }
    val open = items.filter { it.status != SaleStatus.SOLD }
    val sold = items.filter { it.status == SaleStatus.SOLD }
    ResponsiveRow(compactColumns = 2) {
        Kpi(tr("Beklenen gelir", "Expected income"), open.map { it.expected }.sum(), Modifier.cell(), icon = Ico.Tag,
            hint = tr("${open.size} eşya · ${open.count { it.status == SaleStatus.LISTED }} ilanda", "${open.size} items · ${open.count { it.status == SaleStatus.LISTED }} listed"))
        Kpi(tr("Satılan", "Sold"), sold.mapNotNull { it.soldPrice }.sum(), Modifier.cell(), icon = Ico.Check, accent = Semantic.positive,
            valueColor = Semantic.positive, hint = tr("${sold.size} eşya", "${sold.size} items"))
    }
    Spacer(Modifier.height(16.dp))
    SaleStatus.entries.forEach { status ->
        val list = items.filter { it.status == status }.sortedByDescending { it.expected }
        if (list.isEmpty()) return@forEach
        Text(erp.core.text.upper(status.label) + "  ·  ${list.size}", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Panel(padding = 0.dp) {
            list.forEachIndexed { i, item -> key(item.id) {
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SaleRow(state, item)
            }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SaleRow(state: AppState, item: SaleItem) {
    val goal = item.goalId?.let { id -> state.data.goals.firstOrNull { it.id == id } }
    Column(Modifier.fillMaxWidth().clickable { state.dialog = Dialog.SaleForm(item) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Ico.Tag, when (item.status) { SaleStatus.TO_LIST -> Semantic.warning; SaleStatus.LISTED -> MaterialTheme.colorScheme.primary; SaleStatus.SOLD -> Semantic.positive }, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        item.where.ifBlank { null },
                        item.minimum?.let { tr("en az ${it.fmt()}", "min ${it.fmt()}") },
                        goal?.let { tr("→ ${it.name}", "→ ${it.name}") },
                        item.soldAt?.let { tr("${it.short()} satıldı", "sold ${it.short()}") },
                    ).joinToString(" · ").ifEmpty { item.status.label },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text((item.soldPrice ?: item.expected).fmt(), fontWeight = FontWeight.SemiBold,
                color = if (item.status == SaleStatus.SOLD) Semantic.positive else Color.Unspecified)
        }
        if (item.status != SaleStatus.SOLD) Row(Modifier.padding(start = 48.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.status == SaleStatus.TO_LIST) ActionChip(Ico.Upload, tr("İlana koydum", "Listed it"), { state.saveSale(item.copy(status = SaleStatus.LISTED), false) })
            ActionChip(Ico.Check, tr("Satıldı", "Sold"), { state.dialog = Dialog.SaleSold(item.id) }, Semantic.positive)
        }
    }
}

@Composable
fun SaleFormDialog(state: AppState, existing: SaleItem?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var expected by remember { mutableStateOf(existing?.expected?.input() ?: "") }
    var minimum by remember { mutableStateOf(existing?.minimum?.input() ?: "") }
    var where by remember { mutableStateOf(existing?.where ?: "") }
    var status by remember { mutableStateOf(existing?.status ?: SaleStatus.TO_LIST) }
    var goalId by remember { mutableStateOf(existing?.goalId) }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    val e = parseMoneyInput(expected)
    val mn = minimum.takeIf { it.isNotBlank() }?.let(::parseMoneyInput)
    FormDialog(
        if (existing == null) tr("Satılacak eşya", "Item for sale") else existing.name, onClose,
        onConfirm = {
            state.saveSale(
                (existing ?: SaleItem(newId(), "", Money.ZERO, addedAt = state.today)).copy(
                    name = name.trim(), expected = e!!, minimum = mn, where = where.trim(), status = status, goalId = goalId, note = note.trim(),
                ),
                existing == null,
            )
            onClose()
        },
        confirmEnabled = name.isNotBlank() && e != null && (minimum.isBlank() || mn != null), icon = Ico.Tag,
    ) {
        FormField(tr("Ne satılacak?", "What are you selling?"), name, { name = it }, Modifier.fillMaxWidth(), hint = tr("ör. Eski telefon", "e.g. Old phone"))
        FormField(tr("Beklenen fiyat (TL)", "Expected price (TL)"), expected, { expected = it }, Modifier.fillMaxWidth(), error = expected.isNotEmpty() && e == null)
        FormField(tr("En düşük kabul (isteğe bağlı)", "Lowest acceptable (optional)"), minimum, { minimum = it }, Modifier.fillMaxWidth(), error = minimum.isNotBlank() && mn == null)
        FormField(tr("Nerede ilanda?", "Where is it listed?"), where, { where = it }, Modifier.fillMaxWidth(), hint = "Sahibinden, Dolap, Letgo…")
        if (existing?.status != SaleStatus.SOLD) ChipSelector(tr("Durum", "Status"), listOf(SaleStatus.TO_LIST, SaleStatus.LISTED), status, { it.label }) { status = it }
        val goals = state.data.goals.filter { it.isOpen }
        if (goals.isNotEmpty()) ChipSelector(tr("Satış parası hangi hedefe gitsin? (isteğe bağlı)", "Which goal gets the money? (optional)"),
            listOf<String?>(null) + goals.map { it.id }, goalId, { id -> id?.let { i -> goals.first { it.id == i }.name } ?: tr("Hiçbiri", "None") }) { goalId = it }
        FormField(tr("Not", "Note"), note, { note = it }, Modifier.fillMaxWidth())
        if (existing != null) TextButton({ state.deleteSale(existing); onClose() }) { Text(tr("Sil", "Delete"), color = Semantic.danger) }
    }
}

@Composable
fun SaleSoldDialog(state: AppState, itemId: String, onClose: () -> Unit) {
    val item = state.data.sales.firstOrNull { it.id == itemId } ?: return onClose()
    var price by remember { mutableStateOf(item.expected.input()) }
    val accounts = state.data.accounts.filter { it.currency == Currency.TRY }
    // Hedef: hesap id'si, "cash" ya da null (hiçbir yere)
    var target by remember { mutableStateOf<String?>(accounts.firstOrNull { it.kind == AccountKind.CHECKING }?.id ?: "cash") }
    val p = parseMoneyInput(price)
    val goal = item.goalId?.let { id -> state.data.goals.firstOrNull { it.id == id } }
    FormDialog(
        tr("${item.name} satıldı", "${item.name} sold"), onClose,
        onConfirm = { state.sell(item, p!!, target?.takeIf { it != "cash" }, target == "cash"); onClose() },
        confirmEnabled = p != null && !p.isZero, confirmText = tr("Kaydet", "Save"), icon = Ico.Check,
    ) {
        FormField(tr("Satış fiyatı (TL)", "Sale price (TL)"), price, { price = it }, Modifier.fillMaxWidth(), error = price.isNotEmpty() && p == null)
        item.minimum?.let { m -> if (p != null && p < m) Text(tr("En düşük kabul fiyatınızın (${m.fmt()}) altında.", "Below your lowest acceptable price (${m.fmt()})."), color = Semantic.warning, style = MaterialTheme.typography.bodySmall) }
        ChipSelector(tr("Para nereye geldi?", "Where did the money go?"), accounts.map<BankAccount, String?> { it.id } + "cash" + null, target,
            { t -> when (t) { null -> tr("Kaydetme", "Don't record"); "cash" -> tr("Nakit (cüzdan)", "Cash (wallet)"); else -> accounts.first { it.id == t }.name } }) { target = it }
        if (goal != null) Hint(tr("Tutar \"${goal.name}\" hedefinin birikimine de eklenir.", "The amount is also added to the \"${goal.name}\" goal's savings."))
    }
}

// ---------------------------------------------------------------- Ortak

@Composable
private fun EmptyAssets(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, button: String, onClick: () -> Unit) {
    Panel {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(icon, MaterialTheme.colorScheme.primary, 48.dp)
            Spacer(Modifier.height(12.dp))
            Text(title, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            ActionChip(Ico.Plus, button, onClick, filled = true)
        }
    }
}
