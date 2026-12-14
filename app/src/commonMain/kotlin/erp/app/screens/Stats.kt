package erp.app.screens

import androidx.compose.animation.core.Animatable
import erp.core.text.tr
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.Screen
import erp.app.ui.*
import erp.core.analysis.Stats
import erp.core.budget.SpendCategory
import erp.core.model.Money
import erp.core.model.sum
import kotlinx.datetime.plus

private val shortMonths get() = erp.core.text.monthsShort
private val weekdayNames get() = erp.core.text.weekdaysLong

@Composable
fun StatsScreen(state: AppState) {
    val monthly = remember(state.language, state.statementRevision, state.data.categoryRules, state.data.cash) { Stats.monthly(state.statements.toList(), state.data.categoryRules, state.data.cash) }
    if (monthly.isEmpty()) {
        ScreenScaffold(erp.app.Screen.STATS.title) { Panel { Hint(tr("Henüz harcama yok. Ekstre yükledikçe aylık karşılaştırmalar burada belirir.", "No spending yet. Monthly comparisons appear here as you import statements.")) } }
        return
    }
    val shown = monthly.takeLast(12)
    // Seçim ay kimliğiyle tutulur: yeni ekstre gelince son aya sıfırlanmaz (ay artık listede yoksa son ay)
    var selected by remember { mutableStateOf(shown.last().first) }
    val sel = shown.firstOrNull { it.first == selected } ?: shown.last()
    val idx = shown.indexOf(sel)
    val total = sel.second.values.sum()
    val prevTotal = shown.getOrNull(idx - 1)?.second?.values?.sum()
    val avg3 = shown.subList((idx - 3).coerceAtLeast(0), idx).map { it.second.values.sum() }.takeIf { it.isNotEmpty() }?.let { l -> Money(l.sumOf { it.minor } / l.size) }

    ScreenScaffold(erp.app.Screen.STATS.title) {
        ResponsiveRow(compactColumns = 2) {
            Kpi(tr("${sel.first.monthLabel()} harcaması", "${sel.first.monthLabel()} spending"), total, Modifier.cell(), icon = Ico.Chart)
            Kpi(tr("Önceki aya göre", "Vs. previous month"), prevTotal?.let { total - it }, Modifier.cell(), icon = Ico.ArrowUp,
                valueColor = prevTotal?.let { if (total > it) Semantic.danger else Semantic.positive } ?: Color.Unspecified,
                hint = prevTotal?.let { percent(total, it) } ?: tr("önceki ay verisi yok", "no data for previous month"), text = if (prevTotal == null) "—" else null)
            Kpi(tr("3 ay ortalamasına göre", "Vs. 3-month average"), avg3?.let { total - it }, Modifier.cell(), icon = Ico.Sort,
                valueColor = avg3?.let { if (total > it) Semantic.danger else Semantic.positive } ?: Color.Unspecified,
                hint = avg3?.let { tr("ortalama ${it.fmt()}", "average ${it.fmt()}") } ?: tr("en az bir önceki ay gerekli", "needs at least one earlier month"), text = if (avg3 == null) "—" else null)
            val year = sel.first.year
            Kpi(tr("$year faiz + vergi", "$year interest + tax"), Stats.creditCostInYear(state.statements.toList(), year), Modifier.cell(), icon = Ico.Percent,
                accent = Semantic.danger, valueColor = Semantic.danger, hint = tr("bu yıl borç kullanmanın maliyeti", "cost of borrowing this year"))
        }
        Spacer(Modifier.height(16.dp))

        Panel {
            SectionTitle(tr("Aylara göre harcama", "Spending by month"), icon = Ico.Chart) { Hint(tr("Bir aya tıklayınca ayrıntısı aşağıda açılır", "Tap a month to see details below")) }
            MonthlyBars(shown, selected) { selected = it }
            Spacer(Modifier.height(10.dp))
            val cats = shown.flatMap { it.second.keys }.distinct().sortedBy { it.ordinal }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                cats.forEach { c -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(c.color, 8.dp); Spacer(Modifier.width(4.dp)); Hint(c.label) } }
            }
        }
        Spacer(Modifier.height(16.dp))

        val compact = LocalCompact.current
        ResponsiveRow {
            Panel(Modifier.cell()) {
                SectionTitle(tr("${sel.first.monthLabel()} · kategoriler", "${sel.first.monthLabel()} · categories"), icon = Ico.Wallet)
                val cats = sel.second.entries.filter { it.value.minor > 0 }.sortedByDescending { it.value.minor }
                val sum = cats.sumOf { it.value.minor }.coerceAtLeast(1)
                val listContent: @Composable ColumnScope.() -> Unit = {
                    cats.take(8).forEach { (c, m) ->
                        val prev = shown.getOrNull(idx - 1)?.second?.get(c)
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(c.icon, null, Modifier.size(16.dp), tint = c.color)
                            Spacer(Modifier.width(8.dp))
                            Text(c.label, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if (prev != null && !prev.isZero) Text(percent(m, prev), style = MaterialTheme.typography.labelSmall,
                                color = if (m > prev) Semantic.danger else Semantic.positive, maxLines = 1, softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp))
                            Text(m.fmt(), fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (compact) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            Donut(cats.map { it.value.minor.toFloat() / sum to it.key.color }, Modifier.size(128.dp), stroke = 13.dp)
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Hint(tr("toplam", "total"))
                                AnimatedMoney(total, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        listContent()
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Donut(cats.map { it.value.minor.toFloat() / sum to it.key.color }, Modifier.size(150.dp), stroke = 14.dp)
                        Spacer(Modifier.width(20.dp))
                        Column(Modifier.weight(1f), content = listContent)
                    }
                }
            }
            Panel(Modifier.cell()) {
                SectionTitle(tr("Haftanın günleri", "Days of the week"), icon = Ico.Calendar) { Hint(tr("son 3 ay", "last 3 months")) }
                val from = shown[(idx - 2).coerceAtLeast(0)].first
                // Geçmiş bir ay seçildiğinde "son 3 ay" o ayla biter, bugüne kadar uzamaz
                val until = sel.first.plus(kotlinx.datetime.DatePeriod(months = 1))
                val days = remember(state.language, state.statementRevision, from, until) { Stats.byWeekday(state.statements.toList(), from, until) }
                val max = days.maxOf { it.minor }.coerceAtLeast(1)
                days.forEachIndexed { i, m ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(weekdayNames[i], Modifier.width(adaptive(96.dp, 86.dp)), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Spacer(Modifier.width(6.dp))
                        Meter(m.minor.toFloat() / max, Modifier.weight(1f), color = if (m.minor == max) Semantic.warning else MaterialTheme.colorScheme.primary)
                        Text(m.fmt(), Modifier.widthIn(min = adaptive(120.dp, 92.dp)).padding(start = 8.dp), maxLines = 1, softWrap = false, textAlign = TextAlign.End, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        ResponsiveRow {
            Panel(Modifier.cell()) {
                SectionTitle(tr("Harcaması en çok artan yerler", "Biggest spending increases"), icon = Ico.ArrowUp) { Hint(tr("önceki aya göre", "vs. previous month")) }
                val rising = remember(state.language, state.statementRevision, sel.first, state.data.merchantAliases) {
                    Stats.risingMerchants(state.statements.toList(), sel.first, state.data.merchantAliases)
                }
                if (idx == 0) Hint(tr("Karşılaştırma için önceki ayın ekstresi gerekli.", "The previous month's statement is needed for comparison."))
                else if (rising.isEmpty()) Hint(tr("Bu ay hiçbir yerde harcama artmamış.", "Spending did not go up anywhere this month."))
                rising.forEach { r ->
                    HoverRow(Modifier.padding(vertical = 2.dp), onClick = { state.screen = Screen.TRANSACTIONS }) { _ ->
                        Text(r.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1)
                        if (LocalCompact.current) Column(horizontalAlignment = Alignment.End) {
                            Text(r.current.fmt(), fontWeight = FontWeight.Medium)
                            Text("+" + r.delta.fmt(), color = Semantic.danger, style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(r.previous.fmt(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Text("  →  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(r.current.fmt(), fontWeight = FontWeight.Medium)
                            Text("  +" + r.delta.fmt(), color = Semantic.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(110.dp), textAlign = TextAlign.End)
                        }
                    }
                }
            }
            Panel(Modifier.cell()) {
                SectionTitle(tr("Faiz + vergi + ücret", "Interest + tax + fees"), icon = Ico.Percent) { Hint(tr("ekstre dönemine göre", "by statement period")) }
                val cost = remember(state.language, state.statementRevision) { Stats.creditCostByMonth(state.statements.toList()) }.takeLast(12)
                val max = cost.maxOfOrNull { it.second.minor }?.coerceAtLeast(1) ?: 1
                if (cost.all { it.second.isZero }) Hint(tr("Hiç faiz ödenmemiş. Harika!", "No interest paid. Great!"))
                else Row(Modifier.fillMaxWidth().height(130.dp), horizontalArrangement = Arrangement.spacedBy(adaptive(8.dp, 3.dp)), verticalAlignment = Alignment.Bottom) {
                    cost.forEach { (m, v) -> Bar(v.minor.toFloat() / max, Semantic.danger, v.fmt(false), shortMonths[m.month.ordinal], Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(6.dp))
                Hint(tr("Toplam ${cost.map { it.second }.sum().fmt()} · ayda ortalama ${Money(cost.sumOf { it.second.minor } / cost.size.coerceAtLeast(1)).fmt()}", "Total ${cost.map { it.second }.sum().fmt()} · ${Money(cost.sumOf { it.second.minor } / cost.size.coerceAtLeast(1)).fmt()} a month on average"))
            }
        }
    }
}

private fun percent(now: Money, before: Money): String {
    if (before.isZero) return ""
    val p = (now.minor - before.minor) * 100.0 / before.minor
    val a = kotlin.math.abs(p)
    val text = if (a >= 10) kotlin.math.round(a).toLong().toString() else (kotlin.math.round(a * 10) / 10.0).toString().removeSuffix(".0").replace('.', ',')
    return (if (p >= 0) "+" else "-") + erp.core.text.percentText(text)
}

@Composable
private fun MonthlyBars(months: List<Pair<kotlinx.datetime.LocalDate, Map<SpendCategory, Money>>>, selected: kotlinx.datetime.LocalDate, onSelect: (kotlinx.datetime.LocalDate) -> Unit) {
    val compact = LocalCompact.current
    val dense = compact && months.size > 6
    val max = months.maxOf { it.second.values.sumOf { m -> m.minor.coerceAtLeast(0) } }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(220.dp), horizontalArrangement = Arrangement.spacedBy(if (dense) 2.dp else if (compact) 6.dp else 10.dp), verticalAlignment = Alignment.Bottom) {
        months.forEach { (m, cats) -> key(m) {
            val total = cats.values.sumOf { it.minor.coerceAtLeast(0) }
            val anim = remember { Animatable(0f) }
            LaunchedEffect(total) { anim.animateTo(total.toFloat() / max, tween(700)) }
            val isSel = m == selected
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                    .background(if (isSel) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                    .clickable { onSelect(m) }.padding(horizontal = if (dense) 1.dp else 4.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
            ) {
                if (!dense || isSel) Text(Money(total).fmt(false).substringBefore(','), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                Column(Modifier.fillMaxWidth(0.72f).weight(1f, fill = false).fillMaxHeight(anim.value.coerceAtLeast(0.01f)).clip(RoundedCornerShape(6.dp))) {
                    cats.entries.filter { it.value.minor > 0 }.sortedBy { it.key.ordinal }.forEach { (c, v) ->
                        Box(Modifier.fillMaxWidth().weight(v.minor.toFloat().coerceAtLeast(1f)).background(c.color.copy(alpha = if (isSel) 1f else 0.75f)))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(if (dense) shortMonths[m.month.ordinal] else "${shortMonths[m.month.ordinal]} ${m.year % 100}",
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
            }
        }
        }
    }
}

@Composable
private fun Bar(fraction: Float, color: Color, top: String, bottom: String, modifier: Modifier) {
    val compact = LocalCompact.current
    val anim = remember { Animatable(0f) }
    LaunchedEffect(fraction) { anim.animateTo(fraction.coerceIn(0.02f, 1f), tween(700)) }
    Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        if (!compact) Text(top, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        Box(Modifier.fillMaxWidth(0.7f).weight(1f, fill = false).fillMaxHeight(anim.value).clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.8f)))
        Text(bottom, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}
