package erp.app

import erp.core.backup.BackupCrypto
import erp.core.text.tr
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Parolayla şifrelenmiş yedek dosyaları (.erpyedek). Yedek, veritabanı anahtarından bağımsızdır:
 * Mac değişse ya da Anahtar Zinciri kaybolsa bile dosya + parola ile her şey geri gelir.
 */
class BackupManager(private val store: PayloadStore, private val appDir: File) : BackupService {
    /** Dosya pencereleri için ana pencere; Main atar. */
    var parent: Frame? = null

    private val defaultFolder: File
        get() {
            val home = System.getProperty("user.home")
            val icloud = File(home, "Library/Mobile Documents/com~apple~CloudDocs")
            return File(if (icloud.isDirectory) icloud else File(home, "Documents"), "Kişisel ERP Yedekleri")
        }

    private val folder get() = store.get(KEY_DIR)?.let(::File) ?: defaultFolder

    override fun status() = BackupService.Status(
        lastBackup = store.get(KEY_LAST),
        autoEnabled = store.get(KEY_AUTO) == "1",
        folder = folder.absolutePath,
        hasSavedPassword = SecretStore.backupPassword(appDir) != null,
    )

    override suspend fun backupNow(password: CharArray?, remember: Boolean): String? {
        val pw = password ?: SecretStore.backupPassword(appDir) ?: error(tr("Kayıtlı yedek parolası yok", "No saved backup password"))
        val dialog = FileDialog(parent, tr("Yedeği kaydet", "Save backup"), FileDialog.SAVE).apply {
            directory = folder.also { it.mkdirs() }.absolutePath
            file = fileName()
            isVisible = true
        }
        val name = dialog.file ?: return null
        val target = File(dialog.directory, if (name.endsWith(EXT)) name else "$name$EXT")
        // İçerik bellekteki depodan hemen alınır; şifreleme ve dosya yazımı arka planda (pencere donmasın)
        val payload = exportPayload()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            writeAtomically(target, BackupCrypto.encrypt(payload, pw))
        }
        store.set(KEY_LAST, DesktopData.now())
        if (password != null && remember) SecretStore.setBackupPassword(appDir, password)
        return target.absolutePath
    }

    override fun setAuto(enabled: Boolean) {
        if (enabled && SecretStore.backupPassword(appDir) == null) error(tr("Otomatik yedek için önce parolayı hatırlatarak bir yedek alın", "For automatic backup, first take a backup with the password remembered"))
        store.set(KEY_AUTO, if (enabled) "1" else "0")
    }

    override fun chooseFolder(): String? {
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            val dialog = FileDialog(parent, tr("Yedek klasörünü seçin", "Choose the backup folder"), FileDialog.LOAD).apply {
                directory = folder.parentFile?.absolutePath
                isVisible = true
            }
            val name = dialog.file ?: return null
            val dir = File(dialog.directory, name)
            store.set(KEY_DIR, dir.absolutePath)
            return dir.absolutePath
        } finally {
            System.setProperty("apple.awt.fileDialogForDirectories", "false")
        }
    }

    override fun forgetPassword() {
        SecretStore.setBackupPassword(appDir, null)
        store.set(KEY_AUTO, "0")
    }

    override fun pickBackupFile(onPicked: (String) -> Unit) { pickBackupFile()?.let(onPicked) }

    private fun pickBackupFile(): String? {
        val dialog = FileDialog(parent, tr("Yedek dosyasını seçin", "Choose the backup file"), FileDialog.LOAD).apply {
            directory = folder.takeIf { it.isDirectory }?.absolutePath
            setFilenameFilter { _, n -> n.endsWith(EXT) }
            isVisible = true
        }
        return dialog.file?.let { File(dialog.directory, it).absolutePath }
    }

    override fun restore(path: String, password: CharArray): BackupService.Restored {
        val file = File(path)
        if (file.length() > BackupCrypto.MAX_FILE_BYTES) throw BackupCrypto.TooLargeException()
        val payload = BackupCrypto.decrypt(file.readBytes(), password)
        // Geri yüklemeden önce mevcut hâlin güvenlik kopyası (aynı parolayla), yanlışlıkla üzerine yazmaya karşı.
        // Kopya alınamazsa geri yükleme yapılmaz: kullanıcıya söylenen güvence boşa çıkmasın.
        // Her geri yükleme kendi zaman damgalı kopyasını yazar (ikinci bir geri yükleme ilk kopyayı ezmesin); en yeni [KEEP_SAFETY] tutulur
        runCatching { writeSafety(appDir, RESTORE_PREFIX, password) }.onFailure { e ->
            throw IllegalStateException(tr(
                "Mevcut verilerin güvenlik kopyası alınamadığı için geri yükleme yapılmadı; verilerinize dokunulmadı. (${e.message})",
                "Restore cancelled because a safety copy of your current data could not be written; nothing was changed. (${e.message})",
            ), e)
        }
        return store.replaceWith(payload)
    }

    /**
     * Otomatik yedek açıksa ve son yedek [AUTO_DAYS] günden eskiyse klasöre yeni yedek yazar,
     * en yeni [KEEP] otomatik yedeği tutar. Yazılan dosyayı döner.
     */
    suspend fun autoBackupIfDue(): File? {
        if (store.get(KEY_AUTO) != "1") return null
        val last = store.get(KEY_LAST)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        if (last != null && Duration.between(last, LocalDateTime.now()).toDays() < AUTO_DAYS) return null
        val pw = SecretStore.backupPassword(appDir) ?: return null
        val dir = folder.also { it.mkdirs() }
        val target = File(dir, "otomatik-" + fileName())
        val payload = exportPayload()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writeAtomically(target, BackupCrypto.encrypt(payload, pw)) }
        store.set(KEY_LAST, DesktopData.now())
        dir.listFiles { f -> f.name.startsWith("otomatik-") && f.name.endsWith(EXT) }.orEmpty()
            .sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        return target
    }

    override fun safetyCopyBeforeDelete(): String? {
        val pw = SecretStore.backupPassword(appDir) ?: return null
        return writeSafety(folder.also { it.mkdirs() }, DELETE_PREFIX, pw).name
    }

    /** [dir] içine "[prefix]2026-12-08 14.30.05.erpyedek" yazar ve aynı önekli en yeni [KEEP_SAFETY] dosyayı tutar. */
    private fun writeSafety(dir: File, prefix: String, password: CharArray): File {
        val stamp = LocalDateTime.now().withNano(0).toString().replace('T', ' ').replace(':', '.')
        val target = File(dir, "$prefix$stamp$EXT")
        write(target, password, markLast = false)
        dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(EXT) }.orEmpty()
            .sortedByDescending { it.name }.drop(KEEP_SAFETY).forEach { it.delete() }
        return target
    }

    private fun write(target: File, password: CharArray, markLast: Boolean = true) {
        val bytes = BackupCrypto.encrypt(exportPayload(), password)
        writeAtomically(target, bytes)
        // "Son yedek" yalnızca dosya gerçekten yerine konduktan sonra güncellenir
        if (markLast) store.set(KEY_LAST, DesktopData.now())
    }

    private fun exportPayload() = store.export(DesktopData.now())

    private fun fileName() = "Budget yedek ${LocalDate.now()}$EXT"

    companion object {
        const val EXT = ".erpyedek"
        private const val KEY_LAST = "backup_last"
        private const val KEY_AUTO = "backup_auto"
        private const val KEY_DIR = "backup_dir"
        const val AUTO_DAYS = 7L
        const val KEEP = 8
        const val KEEP_SAFETY = 5
        const val RESTORE_PREFIX = "geri-yukleme-oncesi-"
        const val DELETE_PREFIX = "silme-oncesi-"
    }
}

/**
 * Geçici dosyaya yazar, diske işler (fsync) ve hedefin üzerine tek adımda taşır.
 * Yarıda kalırsa hedef dosya eski hâliyle kalır; başaramazsa hata fırlatır ve geçici dosyayı siler.
 */
internal fun writeAtomically(target: File, bytes: ByteArray) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        java.io.FileOutputStream(tmp).use { out -> out.write(bytes); out.fd.sync() }
        try {
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            // Bazı bulut / ağ klasörleri tek adımda taşımayı desteklemez; yine de üzerine yazarak taşı
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Throwable) {
        tmp.delete()
        throw e
    }
}
