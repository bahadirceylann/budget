package erp.app.ui

import androidx.compose.foundation.background
import erp.core.text.tr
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
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Tarih alanı: elle yazılabilir (gg.aa.yyyy) ya da takvim simgesinden küçük ay takviminden seçilir.
 * Altında "Bugün / Yarın / Ay sonu / +1 ay" kısa düğmeleri vardır.
 */
@Composable
fun DateField(
    label: String, value: String, onChange: (String) -> Unit, today: LocalDate,
    modifier: Modifier = Modifier, optional: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val parsed = parseDateInput(value)
    Column(modifier) {
        Box {
            OutlinedTextField(
                value, onChange, label = { Text(label) }, singleLine = true,
                isError = !(optional && value.isBlank()) && parsed == null,
                trailingIcon = { IconButton({ open = true }) { Icon(Ico.Calendar, tr("Takvimden seç", "Pick from calendar"), Modifier.size(18.dp)) } },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(open, { open = false }) {
                MiniCalendar(parsed ?: today, today) { onChange(it.input()); open = false }
            }
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val monthEnd = LocalDate(today.year, today.month, 1).plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
            val base = parsed ?: today
            QuickDate(tr("Bugün", "Today")) { onChange(today.input()) }
            QuickDate(tr("Yarın", "Tomorrow")) { onChange(today.plus(DatePeriod(days = 1)).input()) }
            QuickDate(tr("Ay sonu", "End of month")) { onChange(monthEnd.input()) }
            QuickDate(tr("+1 ay", "+1 month")) { onChange(base.plus(DatePeriod(months = 1)).input()) }
            if (optional && value.isNotBlank()) QuickDate(tr("Temizle", "Clear")) { onChange("") }
        }
    }
}

@Composable
private fun QuickDate(text: String, onClick: () -> Unit) = Text(
    text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
        .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 3.dp),
)

private val dayNames get() = erp.core.text.weekdaysMini

@Composable
fun MiniCalendar(selected: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    // Hızlı tarih düğmeleriyle başka bir aya geçilince takvim de o aya atlar
    var month by remember(selected.year, selected.month) { mutableStateOf(LocalDate(selected.year, selected.month, 1)) }
    Column(Modifier.width(260.dp).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(Ico.ChevronLeft, tr("Önceki ay", "Previous month"), { month = month.plus(DatePeriod(months = -1)) }, size = 28.dp)
            Text(month.monthLabel(), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconAction(Ico.Chevron, tr("Sonraki ay", "Next month"), { month = month.plus(DatePeriod(months = 1)) }, size = 28.dp)
        }
        Row { dayNames.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
        val offset = month.dayOfWeek.ordinal
        val days = month.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).day
        (0 until (offset + days + 6) / 7).forEach { w ->
            Row {
                (0 until 7).forEach { d ->
                    val n = w * 7 + d - offset + 1
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(1.dp), contentAlignment = Alignment.Center) {
                        if (n in 1..days) {
                            val date = LocalDate(month.year, month.month, n)
                            val sel = date == selected
                            Box(
                                Modifier.fillMaxSize().clip(CircleShape)
                                    .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable { onPick(date) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("$n", style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (date == today || sel) FontWeight.Bold else FontWeight.Normal,
                                    color = when { sel -> Color.White; date == today -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface })
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Yerinde tarih değiştirme: [content] tıklanınca küçük takvim açılır, seçilen gün [onPick] ile döner.
 * [extra] takvimin altına kısa düğmeler eklemek içindir.
 */
@Composable
fun DatePick(
    selected: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit, title: String? = null,
    content: @Composable (open: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        content { open = true }
        DropdownMenu(open, { open = false }) {
            if (title != null) Text(title, Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp), fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge)
            MiniCalendar(selected, today) { if (it != selected) onPick(it); open = false }
        }
    }
}

/** Tıklanınca takvim açan, düzenlenebilir olduğunu belli eden tarih yazısı. */
@Composable
fun DateChip(text: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector = Ico.Calendar, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(12.dp), tint = color)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(4.dp))
        Icon(Ico.Edit, tr("Tarihi değiştir", "Change date"), Modifier.size(11.dp), tint = color.copy(alpha = 0.7f))
    }
}
