package erp.app.screens

import androidx.compose.animation.core.Animatable
import erp.core.text.tr
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppState
import kotlinx.datetime.plus
import kotlinx.datetime.DatePeriod
import erp.app.id
import erp.app.paymentEvents
import erp.app.PayEvent
import erp.app.Dialog
import erp.app.Screen
import erp.core.budget.cardKey
import erp.app.ui.*
import erp.core.analysis.byMerchant
import erp.core.analysis.daysBetween
import erp.core.analysis.summary
import erp.core.budget.Bill
import erp.core.model.Money
import erp.core.model.sum
import kotlinx.datetime.LocalDate

@Composable
fun ScreenScaffold(
    title: String, subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalCompact.current
    val side = if (compact) 16.dp else 32.dp
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = side, end = side, top = if (compact) 8.dp else 18.dp, bottom = 96.dp)) {
        if (compact) {
            // Telefonda sayfa başlığı üst çubukta durur; burada yalnızca sayfanın durumu (ay, sayı) ve düğmeleri
            if (subtitle != null) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions,
            )
            ShortcutRow(Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(12.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold)
                    if (subtitle != null) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            ShortcutRow(Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(20.dp))
        }
        content()
    }
}

/** Sayfayla ilgili kısayollar (bkz. [erp.app.screenShortcuts]): küçük, renkli ana düğmelerden ayrışan hap düğmeler. */
@Composable
private fun ShortcutRow(modifier: Modifier) {
    val items = erp.app.LocalShortcuts.current
    if (items.isEmpty()) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { sc ->
            val c = sc.color ?: MaterialTheme.colorScheme.onSurfaceVariant
            Row(
                Modifier.clip(RoundedCornerShape(50)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                    .pressable(sc.action, 1.04f).padding(start = 9.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(sc.icon, null, Modifier.size(14.dp), tint = c)
                Spacer(Modifier.width(5.dp))
                Text(sc.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
        }
    }
}

@Composable
fun OverviewScreen(state: AppState) {
    val cards = state.latest
    val s = cards.summary()
    val used = s.limitUsage.toFloat()

    ScreenScaffold(erp.app.Screen.OVERVIEW.title) {
        val compact = LocalCompact.current
        ResponsiveRow(if (compact) Modifier else Modifier.height(IntrinsicSize.Min)) {
            // ---- Özet (banka uygulamalarındaki "Net durumum" alanı)
            val t = rememberLoop(16000)
            Column(Modifier.cell(1.5f).fillMaxHeight().clip(RoundedCornerShape(24.dp)).heroBackground(HeroGradient) { t.value }.padding(if (compact) 20.dp else 26.dp)) {
                Text(tr("Toplam kart borcu", "Total card debt"), color = Color.White.copy(alpha = 0.8f))
                AnimatedMoney(s.totalDebt, fontSize = if (compact) 32.sp else 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(18.dp))
                SegmentBar(cards.map { it.totalDebt.minor.toFloat() to it.bank.gradient[1] })
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    cards.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(c.bank.gradient[1].copy(alpha = 1f), 10.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("${c.bank.displayName} ${c.totalDebt.fmt()}", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                ResponsiveRow(spacing = 10.dp, compactColumns = 2, compactSpacing = 10.dp) {
                    HeroStat(tr("Asgari ödeme", "Minimum payment"), s.totalMinimum, Modifier.cell())
                    HeroStat(if (s.totalFees.isZero) tr("Faiz + vergi", "Interest + tax") else tr("Faiz, vergi, ücret", "Interest, tax, fees"), s.costOfCredit, Modifier.cell(), hint = tr("yılda ≈ ${s.annualizedCost.fmt()}", "≈ ${s.annualizedCost.fmt()} a year"))
                    Column(
                        Modifier.cell().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.12f)).padding(14.dp),
                    ) {
                        Text(tr("Limit kullanımı", "Credit used"), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
                        Text(erp.core.text.percentText("${(used * 100).toInt()}"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Spacer(Modifier.height(6.dp))
                        Meter(used, color = if (used > 0.9f) Color(0xFFFFB4A8) else Color.White, height = 5.dp, track = Color.White.copy(alpha = 0.2f))
                    }
                }
            }
            // ---- Hızlı işlemler
            Panel(Modifier.cell().fillMaxHeight()) {
                SectionTitle(tr("Hızlı işlemler", "Quick actions"), icon = Ico.Sparkle)
                val actions: List<Triple<ImageVector, String, Pair<Color, () -> Unit>>> = listOfNotNull(
                    if (!state.fileImport) null else Triple(Ico.Upload, if (state.pdfImport) tr("Ekstre\nyükle", "Import\nstatement") else tr("Dosya\nyükle", "Import\nfile"), MaterialTheme.colorScheme.primary to state.importStatements),
                    Triple(Ico.Repeat, tr("Abonelik\nekle", "Add\nsubscription"), Color(0xFF6E56CF) to { state.dialog = Dialog.SubscriptionForm(null) }),
                    Triple(Ico.Receipt, tr("Fatura\nekle", "Add\nbill"), Color(0xFFF76B15) to { state.dialog = Dialog.BillForm(newBillTemplate(state), true) }),
                    Triple(Ico.Exchange, tr("Hesaplaş", "Settle up"), Semantic.positive to { state.dialog = Dialog.Settle(null) }),
                    // Yapay zekâ anahtarı varsa asistan, yoksa işlemler
                    if (state.ai?.hasKey == true) Triple(Ico.Sparkle, tr("Asistan", "Assistant"), Color(0xFF0091FF) to { state.screen = Screen.ASSISTANT })
                    else Triple(Ico.Transactions, tr("İşlemler", "Transactions"), Color(0xFF0091FF) to { state.screen = Screen.TRANSACTIONS }),
                    // Ekran görüntüsünden ekleme varsa (telefon) komut paletinin yerini alır; palet üstteki aramadan açılır
                    state.importScreenshots?.let { shots -> Triple(Ico.Image, tr("Ekran\ngörüntüsü", "From\nscreenshot"), Color(0xFF0E9F6E) to shots) }
                        ?: Triple(Ico.Command, tr("Komut\npaleti", "Command\npalette"), Color(0xFF8D8D86) to { state.dialog = Dialog.Palette }),
                )
                Spacer(Modifier.weight(1f))
                actions.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        row.forEach { (icon, label, p) -> QuickAction(icon, label, p.first, p.second, Modifier.weight(1f)) }
                    }
                }
                Spacer(Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(26.dp))
        val hidden = state.latestAll.size - cards.size
        SectionTitle(tr("Kartlarım", "My cards"), icon = Ico.Card) {
            if (hidden > 0) ActionChip(Ico.Pause, tr("$hidden pasif kart toplama dahil değil", "$hidden inactive cards not included in totals"), { state.screen = Screen.STATEMENTS })
            else Hint(tr("Karta tıklayınca işlemleri açılır", "Tap a card to see its transactions"))
        }
        ResponsiveRow {
            cards.forEach { c ->
                BankCard(c, state.today, Modifier.cell(), title = state.cardLabels[c.cardKey()] ?: c.bank.displayName, due = state.nextDue(c)) {
                    state.cardFilters = setOf(c.cardKey()); state.periodFilters = emptySet()
                    state.screen = Screen.TRANSACTIONS
                }
            }
            if (!compact) repeat((3 - cards.size).coerceAtLeast(0)) { Spacer(Modifier.cell()) }
        }

        DigestPanel(state, Modifier.fillMaxWidth().padding(top = 26.dp))
        Spacer(Modifier.height(26.dp))
        ResponsiveRow {
            Panel(Modifier.cell(1.2f)) {
                SectionTitle(tr("Yaklaşan ödemeler", "Upcoming payments"), icon = Ico.Calendar) { Hint(tr("önümüzdeki 35 gün", "next 35 days")) }
                val upcoming = remember(state.language, state.data, state.statementRevision, state.cardStates) {
                    paymentEvents(state, state.today.plus(DatePeriod(days = -7)), state.today.plus(DatePeriod(days = 35)))
                        // Ödenmemiş geçmiş faturalar ve gecikmiş kart ödemeleri de gösterilir
                        .filter { !it.done && it.kind != PayEvent.Kind.INCOME && it.kind != PayEvent.Kind.CUTOFF && (it.date >= state.today || it.kind == PayEvent.Kind.BILL || it.kind == PayEvent.Kind.CARD) }
                        .take(10)
                }
                if (upcoming.isEmpty()) Hint(tr("Yaklaşan ödeme yok.", "No upcoming payments."))
                upcoming.forEachIndexed { i, u ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    HoverRow(Modifier.padding(vertical = 2.dp)) { hovered ->
                        Spacer(Modifier.width(4.dp))
                        IconTile(u.icon, u.color, 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(u.title, fontWeight = FontWeight.Medium)
                            Hint(u.subtitle)
                        }
                        if (u.bill != null || (u.statement != null && u.amount != null)) RowActions(hovered) {
                            if (u.bill != null) ActionChip(Ico.Check, tr("Ödedim", "I paid"), { state.markBillPaid(u.bill) }, Semantic.positive)
                            else if (u.statement != null) ActionChip(Ico.Check, tr("Ödedim", "I paid"), { state.dialog = Dialog.CardPay(u.statement.id()) }, Semantic.positive)
                            Spacer(Modifier.width(10.dp))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (u.amountText != null) Text(u.amountText, fontWeight = FontWeight.SemiBold) else Hint(tr("ekstre bekleniyor", "statement pending"))
                            val days = daysBetween(state.today, u.date)
                            Text(
                                when { days < 0 -> tr("${-days} gün gecikti", "${-days} days overdue"); days == 0 -> tr("bugün", "today"); else -> tr("$days gün sonra", "in $days days") },
                                style = MaterialTheme.typography.bodySmall,
                                color = when { days < 0 -> Semantic.danger; days <= 3 -> Semantic.warning; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                TextButton({ state.screen = Screen.CALENDAR }) { Icon(Ico.Calendar, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Takvimde gör", "View in calendar")) }
            }
            Panel(Modifier.cell()) {
                SectionTitle(tr("En çok harcanan yerler", "Top merchants"), icon = Ico.Wallet)
                val merchants = cards.flatMap { it.transactions }.byMerchant().take(8)
                val max = merchants.maxOfOrNull { it.amount.minor } ?: 1
                val palette = listOf(Color(0xFF2F5BEA), Color(0xFF6E56CF), Color(0xFF12A594), Color(0xFFF76B15), Color(0xFFE5484D), Color(0xFF0091FF), Color(0xFF30A46C), Color(0xFFF5A623))
                merchants.forEachIndexed { i, m ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Telefonda ad, çubuğun üstünde tam genişlikte durur: ekstredeki uzun işyeri adları kesilmez
                        if (compact) Column(Modifier.weight(1f)) {
                            Text(m.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Meter(m.amount.minor.toFloat() / max, Modifier.fillMaxWidth(), color = palette[i % palette.size])
                        } else {
                            Text(m.name, modifier = Modifier.width(140.dp), maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Spacer(Modifier.width(6.dp))
                            Meter(m.amount.minor.toFloat() / max, Modifier.weight(1f), color = palette[i % palette.size])
                        }
                        Text(m.amount.fmt(), modifier = Modifier.widthIn(min = if (compact) 92.dp else 120.dp).padding(start = if (compact) 8.dp else 12.dp),
                            fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        Text("${m.count}×", modifier = Modifier.width(if (compact) 28.dp else 34.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: Money, modifier: Modifier, hint: String? = null) {
    val compact = LocalCompact.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.12f)).padding(if (compact) 12.dp else 14.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
        AnimatedMoney(value, fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        if (hint != null) Text(hint, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
    }
}

/** Bankalara göre borç dağılımı: soldan sağa açılan bölümlü çubuk. */
@Composable
private fun SegmentBar(parts: List<Pair<Float, Color>>) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(parts.map { it.first }) { grow.snapTo(0f); grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val total = parts.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(1f)
    Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.18f))) {
        parts.forEachIndexed { i, (v, c) ->
            if (v <= 0f) return@forEachIndexed
            Box(Modifier.weight(v / total * grow.value + 0.0001f).fillMaxHeight().padding(end = if (i < parts.size - 1) 2.dp else 0.dp).background(c))
        }
        if (grow.value < 1f) Spacer(Modifier.weight(1f - grow.value + 0.0001f))
    }
}

fun dueLabel(days: Int) = when {
    days < 0 -> tr("Dönem kapandı", "Period closed")
    days == 0 -> tr("Bugün", "Today")
    else -> tr("$days gün kaldı", "$days days left")
}
