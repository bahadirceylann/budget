package erp.app.screens

import androidx.compose.foundation.background
import erp.core.text.tr
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.BackupService
import erp.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

const val MIN_BACKUP_PASSWORD = 8

/** "2026-12-03T11:08:42" → yedeğin kaç gün önce alındığı; okunamazsa null. */
fun backupAgeDays(last: String?, today: LocalDate): Int? =
    last?.let { runCatching { LocalDate.parse(it.take(10)).daysUntil(today) }.getOrNull() }

/** Kenar çubuğunda ve pencerede gösterilen kısa durum metni. */
fun backupLabel(status: BackupService.Status?, today: LocalDate): String {
    val age = backupAgeDays(status?.lastBackup, today) ?: return tr("Yedek yok", "No backup")
    return when (age) { 0 -> tr("Bugün yedeklendi", "Backed up today"); 1 -> tr("Dün yedeklendi", "Backed up yesterday"); else -> tr("$age gün önce yedeklendi", "Backed up $age days ago") }
}

fun backupNeedsAttention(status: BackupService.Status?, today: LocalDate): Boolean {
    val age = backupAgeDays(status?.lastBackup, today) ?: return true
    return age > 14
}

private enum class Mode { HOME, RESTORE }

@Composable
fun BackupDialog(state: AppState, initialRestorePath: String? = null, onClose: () -> Unit) {
    val service = state.backup ?: return onClose()
    val status = state.backupStatus
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(if (initialRestorePath != null) Mode.RESTORE else Mode.HOME) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Yedek alma alanları
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }
    var changePw by remember { mutableStateOf(false) }
    val needsPassword = status?.hasSavedPassword != true || changePw

    // Geri yükleme alanları
    var restorePath by remember { mutableStateOf(initialRestorePath?.takeIf { it.isNotEmpty() }) }
    val mobile = status?.mobile == true
    fun pick() = runCatching { service.pickBackupFile { restorePath = it; error = null } }.onFailure { error = it.message }
    var restorePw by remember { mutableStateOf("") }

    fun doBackup() {
        if (busy) return
        error = null; busy = true
        val password = if (needsPassword) pw.toCharArray() else null
        scope.launch {
            val result = runCatching { service.backupNow(password, remember) }
            password?.fill('\u0000')
            busy = false
            result.onSuccess { path ->
                if (path == null) return@onSuccess
                state.refreshBackupStatus()
                pw = ""; pw2 = ""; changePw = false
                state.notify(tr("Yedek kaydedildi: ${path.substringAfterLast('/')}", "Backup saved: ${path.substringAfterLast('/')}"))
            }.onFailure { error = it.message ?: tr("Yedek alınamadı", "Backup failed") }
        }
    }

    fun doRestore() {
        val path = restorePath ?: return
        error = null; busy = true
        val password = restorePw.toCharArray()
        scope.launch {
            val result = runCatching { withContext(Dispatchers.Default) { service.restore(path, password) } }
            busy = false
            result.onSuccess { r ->
                state.replaceAll(r)
                state.notify(r.summary)
                onClose()
            }.onFailure {
                error = when (it::class.simpleName) {
                    "WrongPasswordException" -> tr("Parola yanlış ya da dosya bozulmuş.", "Wrong password or damaged file.")
                    "NotABackupException" -> tr("Bu dosya bir Budget yedeği değil.", "This file is not a Budget backup.")
                    else -> it.message ?: tr("Geri yüklenemedi", "Could not restore")
                }
            }
        }
    }

    val backupValid = !needsPassword || (pw.length >= MIN_BACKUP_PASSWORD && pw == pw2)

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        icon = { IconTile(Ico.Shield, MaterialTheme.colorScheme.primary, 44.dp) },
        title = { Text(if (mode == Mode.HOME) tr("Yedekleme", "Backup") else tr("Yedekten geri yükle", "Restore from backup")) },
        text = {
            Column(Modifier.widthIn(min = adaptive(500.dp, 0.dp), max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (mode) {
                    Mode.HOME -> {
                        StatusBanner(status, state.today)

                        SectionLabel(Ico.Upload, tr("Şimdi yedek al", "Back up now"))
                        Hint(if (mobile) status.saveHint ?: tr("Ekstreler, abonelikler, faturalar, kişiler ve kart adları tek bir şifreli dosyaya yazılır. Dosya, Dosyalar uygulamasında \"Budget\" klasörüne kaydedilir; Mac'teki uygulamada da bu parolayla açılır.", "Statements, subscriptions, bills, people and card names are written to a single encrypted file. It is saved to the \"Budget\" folder in the Files app and opens with this password in the Mac app too.")
                            else tr("Ekstreler, abonelikler, faturalar, kişiler ve kart adları tek bir şifreli dosyaya yazılır. Dosya parolasız açılamaz; başka bir Mac'te ya da telefonda da bu parolayla geri yüklenir.", "Statements, subscriptions, bills, people and card names are written to a single encrypted file. It cannot be opened without the password; restore it with this password on another Mac or the phone."))
                        if (needsPassword) {
                            PasswordField(tr("Yedek parolası", "Backup password"), pw, { pw = it },
                                error = pw.isNotEmpty() && pw.length < MIN_BACKUP_PASSWORD,
                                hint = tr("En az $MIN_BACKUP_PASSWORD karakter. Parolayı unutursanız yedek açılamaz; bir yere not edin.", "At least $MIN_BACKUP_PASSWORD characters. If you forget the password the backup can't be opened; write it down."))
                            PasswordField(tr("Parola tekrar", "Repeat password"), pw2, { pw2 = it }, error = pw2.isNotEmpty() && pw2 != pw,
                                hint = if (pw2.isNotEmpty() && pw2 != pw) tr("Parolalar aynı değil", "Passwords don't match") else null)
                            if (!mobile) Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(remember, { remember = it })
                                Text(tr("Anahtar Zinciri'nde hatırla (otomatik yedek için gerekli)", "Remember in Keychain (needed for automatic backup)"), style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Ico.Lock, null, Modifier.size(16.dp), tint = Semantic.positive)
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Kayıtlı parola kullanılacak", "The saved password will be used"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                TextButton({ changePw = true }) { Text(tr("Parolayı değiştir", "Change password")) }
                            }
                        }
                        Button(::doBackup, enabled = backupValid && !busy) {
                            Icon(Ico.Shield, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Yedeği kaydet…", "Save backup…"))
                        }
                        if (busy && mode == Mode.HOME) LinearProgressIndicator(Modifier.fillMaxWidth())

                        if (!mobile) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        SectionLabel(Ico.Cloud, tr("Otomatik yedek", "Automatic backup"))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tr("Haftada bir, uygulama açılınca", "Once a week, when the app opens"), style = MaterialTheme.typography.bodyMedium)
                                Hint(
                                    if (status?.hasSavedPassword == true) tr("Son 8 otomatik yedek tutulur, eskiler silinir.", "The last 8 automatic backups are kept; older ones are deleted.")
                                    else tr("Önce parolayı hatırlatarak bir yedek alın.", "First take a backup with the password remembered."),
                                )
                            }
                            Switch(
                                checked = status?.autoEnabled == true,
                                enabled = status?.hasSavedPassword == true,
                                onCheckedChange = { on ->
                                    runCatching { service.setAuto(on) }.onFailure { error = it.message }
                                    state.refreshBackupStatus()
                                },
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ico.Folder, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Text(prettyFolder(status?.folder), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2)
                            TextButton({ runCatching { service.chooseFolder() }.onFailure { error = it.message }; state.refreshBackupStatus() }) { Text(tr("Değiştir", "Change")) }
                        }
                        if (status?.folder?.contains("CloudDocs") == true)
                            Hint(tr("Klasör iCloud Drive'da; yedekler diğer cihazlarınıza da kopyalanır. Dosyalar şifreli olduğu için Apple dahil kimse içeriği okuyamaz.", "The folder is in iCloud Drive; backups are copied to your other devices. Files are encrypted, so nobody, including Apple, can read them."))
                        if (status?.hasSavedPassword == true) TextButton({ service.forgetPassword(); state.refreshBackupStatus() }) {
                            Text(tr("Kayıtlı parolayı unut", "Forget saved password"), color = Semantic.danger)
                        }

                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        SectionLabel(Ico.Undo, tr("Geri yükle", "Restore"))
                        Hint(if (mobile) status.restoreHint ?: tr("Mac'teki uygulamadan aldığınız .erpyedek dosyasını (iCloud Drive › Kişisel ERP Yedekleri) seçin; her şey bu cihaza gelir.", "Choose the .erpyedek file from the Mac app (iCloud Drive › Kişisel ERP Yedekleri); everything comes to this device.")
                            else tr("Yeni bir bilgisayara geçtiyseniz ya da verileri kaybettiyseniz bir yedek dosyasından her şeyi geri getirin.", "If you moved to a new computer or lost your data, bring everything back from a backup file."))
                        OutlinedButton({ error = null; mode = Mode.RESTORE }) { Text(tr("Yedek dosyası seç…", "Choose backup file…")) }
                    }

                    Mode.RESTORE -> {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Semantic.warning.copy(alpha = 0.12f)).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ico.Alert, null, Modifier.size(20.dp), tint = Semantic.warning)
                            Spacer(Modifier.width(10.dp))
                            Text(if (mobile) tr("Geri yükleme bu cihazdaki tüm ekstre ve bütçe verisinin yerine geçer.", "Restoring replaces all statement and budget data on this device.")
                                else tr("Geri yükleme bu bilgisayardaki tüm ekstre ve bütçe verisinin yerine geçer. Önceki hâl, aynı parolayla uygulama klasörüne güvenlik kopyası olarak yazılır.", "Restoring replaces all statement and budget data on this computer. The previous state is saved to the app folder as a safety copy with the same password."),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                restorePath?.substringAfterLast('/') ?: tr("Dosya seçilmedi", "No file chosen"),
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontWeight = if (restorePath != null) FontWeight.Medium else FontWeight.Normal,
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton({ pick() }) {
                                Icon(Ico.Folder, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Dosya seç", "Choose file"))
                            }
                        }
                        PasswordField(tr("Yedek parolası", "Backup password"), restorePw, { restorePw = it }, onDone = { if (restorePath != null && restorePw.isNotEmpty()) doRestore() })
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                error?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Ico.Alert, null, Modifier.size(16.dp), tint = Semantic.danger)
                        Spacer(Modifier.width(6.dp))
                        Text(it, color = Semantic.danger, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            if (mode == Mode.RESTORE) Button(::doRestore, enabled = restorePath != null && restorePw.isNotEmpty() && !busy,
                colors = ButtonDefaults.buttonColors(containerColor = Semantic.danger)) { Text(tr("Hepsini değiştir ve geri yükle", "Replace everything and restore")) }
            else Button(onClose) { Text(tr("Kapat", "Close")) }
        },
        dismissButton = {
            if (mode == Mode.RESTORE) TextButton({ error = null; if (initialRestorePath != null) onClose() else mode = Mode.HOME }, enabled = !busy) { Text(tr("Geri", "Back")) }
        },
    )
}

@Composable
private fun StatusBanner(status: BackupService.Status?, today: LocalDate) {
    val warn = backupNeedsAttention(status, today)
    val color = if (warn) Semantic.warning else Semantic.positive
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.12f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (warn) Ico.Alert else Ico.Shield, null, Modifier.size(22.dp), tint = color)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(backupLabel(status, today), fontWeight = FontWeight.SemiBold)
            Text(
                if (status?.lastBackup == null) (if (status?.mobile == true) tr("Veriler yalnızca bu cihazda. Telefon değişirse ya da uygulama silinirse kaybolur; bir yedek alın.", "Data is only on this device. It is lost if the phone changes or the app is deleted; take a backup.")
                    else tr("Veritabanı anahtarı yalnızca bu Mac'in Anahtar Zinciri'nde. Mac sıfırlanırsa veriler açılamaz; bir yedek alın.", "The database key is only in this Mac's Keychain. If the Mac is reset the data can't be opened; take a backup."))
                else if (status.autoEnabled) tr("Otomatik yedek açık.", "Automatic backup is on.") else tr("Otomatik yedek kapalı.", "Automatic backup is off."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.SemiBold)
    }

/**
 * Parola alanı (durum tabanlı güvenli metin kutusu: içerik gizlenir, kopyalanamaz). Değer çağıranda da tutulur:
 * yazılan her değişiklik [onChange] ile bildirilir, çağıran değeri değiştirirse (ör. kayıttan sonra temizleme) kutu da güncellenir.
 */
@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit, error: Boolean = false, hint: String? = null, onDone: (() -> Unit)? = null) {
    val field = erp.app.ui.rememberSyncedTextFieldState(value, onChange)
    OutlinedSecureTextField(
        state = field,
        label = { Text(label) },
        isError = error,
        supportingText = hint?.let { { Text(it) } },
        onKeyboardAction = { onDone?.invoke() },
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun prettyFolder(path: String?): String {
    if (path == null) return "—"
    return path.replace(Regex("^/Users/[^/]+/Library/Mobile Documents/com~apple~CloudDocs"), "iCloud Drive")
        .replace(Regex("^/Users/[^/]+"), "~")
}

