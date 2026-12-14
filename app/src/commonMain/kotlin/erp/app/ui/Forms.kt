package erp.app.ui

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import erp.core.model.Money
import kotlinx.datetime.LocalDate

/** "1.234,56" / "1234.56" / "1234" girişlerini kuruşa çevirir. */
fun parseMoneyInput(s: String): Money? = erp.core.budget.parseUserAmount(s)

/** Başında "-" olabilen tutar: "-500" → −500 TL (ör. hedeften para geri alma). */
fun parseSignedMoneyInput(s: String): Money? {
    val t = s.trim()
    return if (t.startsWith("-") || t.startsWith("−")) parseMoneyInput(t.drop(1))?.let { -it } else parseMoneyInput(t)
}

/**
 * Adet / miktar: "1,5", "1.5", "1.234,5", "1,234.5", "1.000.000". Tek bir ayırıcı varsa ondalıktır;
 * iki tür ayırıcı varsa sondaki ondalık, öbürü binliktir; aynı ayırıcı birden çok kez geçiyorsa binliktir.
 */
fun parseQuantityInput(s: String): Double? {
    val t = s.trim().replace(" ", "")
    if (t.isEmpty()) return null
    val lastDot = t.lastIndexOf('.'); val lastComma = t.lastIndexOf(',')
    val normalized = when {
        lastDot >= 0 && lastComma >= 0 -> {
            val dec = if (lastDot > lastComma) '.' else ','
            val thousands = if (dec == '.') ',' else '.'
            t.replace(thousands.toString(), "").replace(dec, '.')
        }
        t.count { it == '.' } > 1 -> t.replace(".", "")
        t.count { it == ',' } > 1 -> t.replace(",", "")
        else -> t.replace(',', '.')
    }
    return normalized.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }
}

/** "03.12.2026" veya "3/12/2026" */
fun parseDateInput(s: String): LocalDate? = runCatching {
    val (d, m, y) = s.trim().split('.', '/', '-').map { it.trim().toInt() }
    LocalDate(if (y < 100) 2000 + y else y, m, d)
}.getOrNull()

fun LocalDate.input() = "${day.toString().padStart(2, '0')}.${(month.ordinal + 1).toString().padStart(2, '0')}.$year"

fun Money.input() = format(withSymbol = false)

@Composable
fun FormField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, error: Boolean = false, hint: String? = null) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, isError = error, modifier = modifier,
        supportingText = hint?.let { { Text(it) } },
    )
}

@Composable
fun <T> ChipSelector(
    label: String, options: List<T>, selected: T, text: (T) -> String,
    icon: ((T) -> androidx.compose.ui.graphics.vector.ImageVector)? = null,
    isSelected: (T) -> Boolean = { it == selected },
    onSelect: (T) -> Unit,
) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { o ->
                FilterChip(
                    isSelected(o), { onSelect(o) }, label = { Text(text(o)) },
                    leadingIcon = when {
                        icon != null -> { { Icon(icon(o), null, Modifier.size(16.dp)) } }
                        isSelected(o) -> { { Icon(Ico.Check, null, Modifier.size(16.dp)) } }
                        else -> null
                    },
                )
            }
        }
    }
}

@Composable
fun FormDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean,
    confirmText: String = tr("Kaydet", "Save"),
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // Telefonda yazılım klavyesi alt alanları ve Kaydet düğmesini örtmesin
        modifier = Modifier.imePadding(),
        icon = icon?.let { { IconTile(it, MaterialTheme.colorScheme.primary, 44.dp) } },
        title = { Text(title) },
        text = { Column(Modifier.widthIn(min = adaptive(480.dp, 0.dp), max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = { Button(onClick = onConfirm, enabled = confirmEnabled) { Icon(Ico.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(confirmText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Vazgeç", "Cancel")) } },
    )
}
