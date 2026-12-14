package erp.app.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.DataPart
import erp.app.Dialog
import erp.app.count
import erp.app.id
import erp.app.ui.*
import erp.core.text.tr

/**
 * Verileri seçerek silme: gruplar tek tek işaretlenir, ekstreler istenirse tek tek seçilir.
 * Silmeden önce ikinci bir onay adımı gösterilir ve oradan yedek alınabilir.
 */
@Composable
fun DeleteDataDialog(state: AppState, onClose: () -> Unit) {
    val counts = remember(state.language, state.data, state.statementRevision, state.cardLabels, state.cardStates) {
        DataPart.entries.associateWith { state.count(it) }
    }
    val available = DataPart.entries.filter { (counts[it] ?: 0) > 0 }
    val cardStatements = remember(state.language, state.statementRevision) {
        state.statements.toList().filter { DataPart.STATEMENTS.owns(it) }
            .sortedWith(compareBy<erp.core.model.CardStatement> { state.cardName(it) }.thenByDescending { it.statementDate })
    }
    var parts by remember { mutableStateOf(emptySet<DataPart>()) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var showStatements by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }

    val everything = available.isNotEmpty() && parts.containsAll(available)
    // Ekstreler grubu seçiliyse tek tek seçim anlamsız: hepsi gider
    val single = if (DataPart.STATEMENTS in parts) emptySet() else picked
    val nothing = parts.isEmpty() && single.isEmpty()

    AlertDialog(
        onDismissRequest = onClose,
        icon = { IconTile(if (confirming) Ico.Alert else Ico.Trash, Semantic.danger, 44.dp) },
        title = { Text(if (confirming) tr("Emin misiniz?", "Are you sure?") else tr("Verileri sil", "Delete data")) },
        text = {
            Column(
                Modifier.widthIn(min = adaptive(480.dp, 0.dp), max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (confirming) {
                    Text(
                        if (everything) tr("Uygulamadaki tüm veriler silinecek. Tema ve dil gibi tercihler kalır.",
                            "All data in the app will be deleted. Preferences such as theme and language are kept.")
                        else tr("Şunlar silinecek:", "The following will be deleted:"),
                    )
                    if (!everything) {
                        parts.sortedBy { it.ordinal }.forEach { p ->
                            Text("•  ${p.title} (${counts[p] ?: 0})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                        if (single.isNotEmpty()) Text("•  " + tr("${single.size} ekstre", "${single.size} statements"),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Hint(tr("Silindikten hemen sonra çıkan \"Geri al\" ile geri getirebilirsiniz; sonrasında yalnızca yedekten dönülebilir.",
                        "Use \"Undo\" right after deleting to bring it back; after that, only a backup can restore it."))
                    if (state.backup != null) {
                        Spacer(Modifier.height(4.dp))
                        ActionChip(Ico.Shield, tr("Önce yedek al", "Back up first"), { state.dialog = Dialog.Backup() })
                    }
                    return@Column
                }

                if (available.isEmpty()) {
                    Hint(tr("Silinecek veri yok.", "There's no data to delete."))
                    return@Column
                }

                // Tümü
                PartRow(Ico.Trash, tr("Her şeyi sil", "Delete everything"),
                    tr("Uygulamayı ilk kurulduğu hâline döndürür", "Returns the app to a fresh state"),
                    null, everything, strong = true) { parts = if (everything) emptySet() else available.toSet() }
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)

                DataPart.entries.forEach { p ->
                    val n = counts[p] ?: 0
                    if (n == 0) return@forEach
                    PartRow(p.icon, p.title, p.hint, n, p in parts) { parts = if (p in parts) parts - p else parts + p }
                    if (p == DataPart.STATEMENTS && DataPart.STATEMENTS !in parts) {
                        Row(
                            Modifier.padding(start = 48.dp).clip(RoundedCornerShape(8.dp)).clickable { showStatements = !showStatements }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                tr("Ekstreleri tek tek seç", "Choose statements one by one") +
                                    if (picked.isNotEmpty()) tr(" · ${picked.size} seçili", " · ${picked.size} selected") else "",
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(Ico.Chevron, null, Modifier.size(12.dp).rotate(if (showStatements) 90f else 0f), tint = MaterialTheme.colorScheme.primary)
                        }
                        if (showStatements) cardStatements.forEach { st ->
                            val id = st.id()
                            val on = id in picked
                            Row(
                                Modifier.fillMaxWidth().padding(start = 40.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable { picked = if (on) picked - id else picked + id },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(on, { picked = if (on) picked - id else picked + id })
                                Column(Modifier.weight(1f)) {
                                    Text(state.cardName(st), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${st.statementDate.long()} · " + tr("${st.transactions.size} işlem", "${st.transactions.size} transactions"),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!confirming) confirming = true
                    else { state.deleteData(parts, single); onClose() }
                },
                enabled = !nothing,
                colors = ButtonDefaults.buttonColors(containerColor = Semantic.danger),
            ) {
                Icon(Ico.Trash, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                Text(if (confirming) tr("Kalıcı olarak sil", "Delete permanently") else tr("Sil", "Delete"))
            }
        },
        dismissButton = {
            TextButton(onClick = { if (confirming) confirming = false else onClose() }) {
                Text(if (confirming) tr("Geri", "Back") else tr("Vazgeç", "Cancel"))
            }
        },
    )
}

@Composable
private fun PartRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, hint: String, count: Int?, on: Boolean,
    strong: Boolean = false, onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (on) Semantic.danger.copy(alpha = 0.07f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onToggle).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, if (strong) Semantic.danger else MaterialTheme.colorScheme.primary, 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (strong) Semantic.danger else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (count != null) Text(count.toString(), Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Checkbox(on, { onToggle() }, colors = CheckboxDefaults.colors(checkedColor = Semantic.danger))
    }
}
