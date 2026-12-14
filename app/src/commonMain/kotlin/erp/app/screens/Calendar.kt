package erp.app.screens

import androidx.compose.foundation.background
import erp.core.text.tr
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import erp.app.*
import erp.app.ui.*
import erp.core.model.Money
import erp.core.model.sum
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

private val weekdays get() = erp.core.text.weekdaysShort

/** Ay takvimi: kart, abonelik, fatura, gelir ve deneme bitişleri tek yerde. */
@Composable
fun CalendarScreen(state: AppState) {
    var month by remember { mutableStateOf(LocalDate(state.today.year, state.today.month, 1)) }
    var selected by remember { mutableStateOf(state.today) }
    val monthEnd = month.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
    val events = remember(state.language, month, state.data, state.statementRevision, state.cardStates) { paymentEvents(state, month, monthEnd) }
    val byDay = events.groupBy { it.date }

    ScreenScaffold(erp.app.Screen.CALENDAR.title, month.monthLabel(), actions = {
        IconAction(Ico.ChevronLeft, tr("Önceki ay", "Previous month"), { month = month.plus(DatePeriod(months = -1)) })
        ActionChip(Ico.Calendar, tr("Bugün", "Today"), { month = LocalDate(state.today.year, state.today.month, 1); selected = state.today })
        IconAction(Ico.Chevron, tr("Sonraki ay", "Next month"), { month = month.plus(DatePeriod(months = 1)) })
    }) {
        val compact = LocalCompact.current
        ResponsiveRow(compactColumns = 2) {
            // Ortak faturada kişisel pay sayılır (etkinliğin kendisi faturanın tamamını gösterir)
            // Ödenmiş faturalar sayıldığı gibi ödenmiş kartlar da sayılır: kartta kalan değil ekstre borcunun tamamı
            val out = events.filter { it.isPayment }.mapNotNull { e ->
                e.bill?.takeIf { it.isShared }?.myShare()
                    ?: e.statement?.takeIf { e.kind == PayEvent.Kind.CARD }?.totalDebt?.takeIf { !it.isNegative }
                    ?: e.amount
            }.sum()
            val inc = events.filter { it.kind == PayEvent.Kind.INCOME }.mapNotNull { it.amount }.sum()
            Kpi(tr("Bu ayki ödemeler", "This month's payments"), out, Modifier.cell(), icon = Ico.ArrowUp, accent = Semantic.danger, hint = tr("${events.count { it.isPayment }} kalem", "${events.count { it.isPayment }} items") +
                    events.count { it.kind == PayEvent.Kind.CARD && it.amount == null }.let { if (it > 0) if (compact) tr(" · $it kart tutarı bekleniyor", " · $it card amounts pending") else tr(" · $it kart ödemesinin tutarı ekstre kesilince belli olacak", " · $it card payment amounts will be known when the statement is cut") else "" })
            Kpi(tr("Bu ayki gelirler", "This month's income"), inc, Modifier.cell(), icon = Ico.Coins, accent = Semantic.positive, valueColor = Semantic.positive)
            Kpi(tr("Fark", "Difference"), inc - out, Modifier.cell(), icon = Ico.Wallet, valueColor = if ((inc - out).isNegative) Semantic.danger else Semantic.positive,
                hint = tr("kart borçları tam ödenirse", "if card balances are paid in full"))
        }
        Spacer(Modifier.height(16.dp))
        ResponsiveRow {
            Panel(Modifier.cell(1.6f), padding = if (compact) 8.dp else 14.dp) {
                Row {
                    weekdays.forEach { Text(it, Modifier.weight(1f).padding(if (compact) 4.dp else 6.dp), textAlign = if (compact) TextAlign.Center else TextAlign.Unspecified, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                val offset = month.dayOfWeek.ordinal  // Pazartesi = 0
                val days = monthEnd.day
                val cells = ((offset + days + 6) / 7) * 7
                (0 until cells / 7).forEach { w ->
                    Row(Modifier.fillMaxWidth().height(if (compact) 50.dp else 92.dp)) {
                        (0 until 7).forEach { d ->
                            val n = w * 7 + d - offset + 1
                            if (n < 1 || n > days) Spacer(Modifier.weight(1f))
                            else {
                                val date = LocalDate(month.year, month.month, n)
                                DayCell(date, byDay[date].orEmpty(), date == state.today, date == selected, Modifier.weight(1f), compact) { selected = date }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(Modifier.padding(horizontal = if (compact) 6.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Legend(Semantic.danger, tr("Kart", "Card")); Legend(Color(0xFF6E56CF), tr("Abonelik", "Subscription")); Legend(Color(0xFFF76B15), tr("Fatura", "Bill"))
                    Legend(Semantic.positive, tr("Gelir", "Income")); Legend(Semantic.warning, tr("Deneme bitişi", "Trial ends")); Legend(Color(0xFF8D8D86), tr("Hesap kesim", "Cut-off"))
                }
            }
            Panel(Modifier.cell(), padding = if (compact) 14.dp else 20.dp) {
                SectionTitle(selected.long(), icon = Ico.Calendar)
                val dayEvents = if (selected.year == month.year && selected.month == month.month) byDay[selected].orEmpty() else paymentEvents(state, selected, selected)
                if (dayEvents.isEmpty()) Hint(tr("Bu gün için ödeme ya da gelir yok.", "No payments or income on this day."))
                dayEvents.forEach { e -> EventRow(state, e) }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(10.dp))
                Text(tr("Önümüzdeki 7 gün", "Next 7 days"), fontWeight = FontWeight.SemiBold)
                val week = remember(state.language, state.data, state.statementRevision) { paymentEvents(state, state.today, state.today.plus(DatePeriod(days = 7))).filter { !it.done } }
                if (week.isEmpty()) Hint(tr("Bir hafta içinde ödeme yok.", "No payments within a week."))
                week.forEach { e -> EventRow(state, e, showDate = true) }
                if (!compact && state.systemNotifications) {
                    Spacer(Modifier.height(10.dp))
                    NotificationToggle(state)
                }
            }
        }
    }
}

@Composable
private fun DayCell(date: LocalDate, events: List<PayEvent>, today: Boolean, selected: Boolean, modifier: Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    if (compact) {
        // Telefonda gün kutusu: sayı ve altında olay türü noktaları; ayrıntı alttaki panelde
        Column(
            modifier.fillMaxHeight().padding(1.dp).clip(RoundedCornerShape(8.dp))
                .background(if (selected) primary.copy(alpha = 0.12f) else Color.Transparent)
                .border(if (selected) 1.5.dp else 0.dp, if (selected) primary else Color.Transparent, RoundedCornerShape(8.dp))
                .clickable(onClick = onClick).padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (today) primary else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Text("${date.day}", style = MaterialTheme.typography.labelMedium, fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
                    color = if (today) Color.White else MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                events.map { it.kindColor().copy(alpha = if (it.done) 0.35f else 1f) }.distinct().take(4).forEach { Dot(it, 5.dp) }
            }
        }
        return
    }
    Column(
        modifier.fillMaxHeight().padding(2.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(if (selected) 1.5.dp else 0.dp, if (selected) primary else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(6.dp),
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (today) primary else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text("${date.day}", style = MaterialTheme.typography.labelMedium, fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
                color = if (today) Color.White else MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.height(4.dp))
        events.take(3).forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                Dot(e.kindColor(), 6.dp)
                Spacer(Modifier.width(4.dp))
                Text(e.title, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    textDecoration = if (e.done) TextDecoration.LineThrough else null,
                    color = if (e.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (events.size > 3) Text("+${events.size - 3}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun PayEvent.kindColor() = when (kind) {
    PayEvent.Kind.CARD -> Semantic.danger
    PayEvent.Kind.SUBSCRIPTION -> Color(0xFF6E56CF)
    PayEvent.Kind.BILL -> Color(0xFFF76B15)
    PayEvent.Kind.INCOME -> Semantic.positive
    PayEvent.Kind.TRIAL -> Semantic.warning
    PayEvent.Kind.CUTOFF -> Color(0xFF8D8D86)
}

@Composable
private fun Legend(color: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Dot(color, 8.dp); Spacer(Modifier.width(5.dp)); Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun EventRow(state: AppState, e: PayEvent, showDate: Boolean = false) {
    HoverRow(Modifier.padding(vertical = 2.dp)) { hovered ->
        IconTile(e.icon, e.color, 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(e.title, fontWeight = FontWeight.Medium, maxLines = 1, textDecoration = if (e.done) TextDecoration.LineThrough else null)
            Hint((if (showDate) "${e.date.short()} · " else "") + e.subtitle)
        }
        RowActions(hovered) {
            if (!e.done) {
                if (e.bill != null) IconAction(Ico.Check, tr("Ödedim", "I paid"), { state.markBillPaid(e.bill) }, Semantic.positive)
                if (e.statement != null && e.amount != null && e.kind == PayEvent.Kind.CARD) IconAction(Ico.Check, tr("Ödedim", "I paid"), { state.dialog = Dialog.CardPay(e.statement.id()) }, Semantic.positive)
            }
            RescheduleAction(state, e)
        }
        if (e.amountText != null) Text(e.amountText, fontWeight = FontWeight.SemiBold, color = if (e.kind == PayEvent.Kind.INCOME) Semantic.positive else Color.Unspecified)
    }
}

@Composable
private fun NotificationToggle(state: AppState) {
    val on = state.remindersEnabled
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ico.Bell, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("Hatırlatma bildirimleri", "Reminder notifications"), fontWeight = FontWeight.Medium)
            Hint(if (state.remindersWhileClosed) tr("Son ödemeye 2 gün kala ve son gün sabah bildirim gelir; uygulama kapalıyken de.", "A notification arrives 2 days before and on the due date, even when the app is closed.")
                else tr("Son ödeme 2 gün kala, uygulama açıkken sistem bildirimi gösterilir.", "A system notification is shown 2 days before the due date while the app is open."))
        }
        Switch(on, { state.setRemindersEnabledValue(it) })
    }
}

/** Olayın tarihini yerinde değiştirme: fatura son ödemesi, abonelik tahsili, deneme bitişi ya da kartın kesim günleri. */
@Composable
private fun RescheduleAction(state: AppState, e: PayEvent) {
    val sub = e.subscription
    when {
        e.bill != null -> DatePick(e.date, state.today, { state.moveBillDue(e.bill, it) }, tr("Son ödeme tarihi", "Due date")) { open ->
            IconAction(Ico.Calendar, tr("Tarihi değiştir", "Change date"), open)
        }
        sub != null && e.kind == PayEvent.Kind.SUBSCRIPTION -> DatePick(e.date, state.today, { state.moveSubscription(sub, e.date, it) }, tr("Tahsil tarihi (sonrakiler de kayar)", "Charge date (later ones shift too)")) { open ->
            IconAction(Ico.Calendar, tr("Tahsil tarihini değiştir", "Change charge date"), open)
        }
        sub != null && e.kind == PayEvent.Kind.TRIAL -> DatePick(e.date, state.today, { state.moveTrialEnd(sub, it) }, tr("Deneme bitişi", "Trial ends")) { open ->
            IconAction(Ico.Calendar, tr("Tarihi değiştir", "Change date"), open)
        }
        e.statement != null -> CardCycleEditor(state, e.statement) { open -> IconAction(Ico.Scissors, tr("Kesim ve son ödeme günlerini düzenle", "Edit cut-off and due days"), open) }
    }
}
