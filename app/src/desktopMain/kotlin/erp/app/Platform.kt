package erp.app

import java.awt.FileDialog
import erp.core.text.tr
import java.awt.Frame
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

object Files {
    /** Kaydet penceresi; kullanıcı vazgeçerse null. */
    fun save(parent: Frame?, title: String, suggested: String, content: String): File? {
        val dialog = FileDialog(parent, title, FileDialog.SAVE).apply {
            directory = File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory }?.absolutePath
            file = suggested
            isVisible = true
        }
        val name = dialog.file ?: return null
        return File(dialog.directory, name).also { it.writeText(content, Charsets.UTF_8) }
    }

    fun pickTable(parent: Frame?): File? {
        val dialog = FileDialog(parent, tr("CSV ya da Excel dosyası seçin", "Choose a CSV or Excel file"), FileDialog.LOAD).apply {
            setFilenameFilter { _, n -> n.lowercase().let { l -> listOf(".csv", ".txt", ".tsv", ".xlsx", ".xls", ".htm", ".html").any(l::endsWith) } }
            isVisible = true
        }
        return dialog.file?.let { File(dialog.directory, it) }
    }

    /** Bankaların CSV'leri UTF-8 ya da Windows-1254 (Türkçe) olabilir. */
    fun readText(f: File): String {
        // Banka dökümü bu boyutu geçmez; yanlış seçilen dev dosya belleği doldurmasın
        if (f.length() > 32L * 1024 * 1024) throw java.io.IOException(erp.core.text.tr("Dosya çok büyük (en fazla 32 MB).", "File is too large (max 32 MB)."))
        val bytes = f.readBytes()
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1254"))
        }
    }
}

/** macOS bildirim merkezi; osascript ile, metinler argüman olarak verilir (komut içine gömülmez). */
object Notifier {
    fun show(title: String, body: String) {
        if (!System.getProperty("os.name").lowercase().contains("mac")) return
        bestEffort {
            ProcessBuilder(
                "osascript", "-e", "on run argv", "-e", "display notification (item 2 of argv) with title (item 1 of argv)", "-e", "end run",
                title, body,
            ).redirectErrorStream(true).start().waitFor(5, TimeUnit.SECONDS)
        }
    }
}

/**
 * Uygulama kilidi: Touch ID ya da Mac parolası (sistemin kendi penceresi). Küçük bir Swift yardımcı programı
 * ilk kullanımda derlenir (Xcode komut satırı araçları gerekir); yoksa kilit kullanılamaz.
 */
class TouchIdLock(private val appDir: File) : AppLock {
    private val helper = File(appDir, "bin/budget-kilit")

    override fun available(): Boolean {
        // Eski adla (kerp-kilit) derlenmiş yardımcıyı kaldır: Touch ID penceresinde uygulamanın adı görünsün
        File(appDir, "bin").listFiles { f -> f.name.startsWith("kerp-kilit") }?.forEach { it.delete() }
        return helper.canExecute() || compile()
    }

    override fun authenticate(reason: String): Boolean = runCatching {
        if (!available()) return false
        val p = ProcessBuilder(helper.absolutePath, reason).redirectErrorStream(true).start()
        p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private fun compile(): Boolean = runCatching {
        val swiftc = File("/usr/bin/swiftc").takeIf { it.canExecute() } ?: return false
        helper.parentFile.mkdirs()
        val src = File(helper.parentFile, "budget-kilit.swift").apply { writeText(SOURCE) }
        val p = ProcessBuilder(swiftc.absolutePath, "-O", "-o", helper.absolutePath, src.absolutePath).redirectErrorStream(true).start()
        p.waitFor(180, TimeUnit.SECONDS) && p.exitValue() == 0 && helper.canExecute()
    }.getOrDefault(false)

    companion object {
        private val SOURCE = """
            import Foundation
            import LocalAuthentication
            let ctx = LAContext()
            var err: NSError?
            guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &err) else { exit(2) }
            let reason = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "Budget kilidini açın"
            let sem = DispatchSemaphore(value: 0)
            var ok = false
            ctx.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) { success, _ in ok = success; sem.signal() }
            sem.wait()
            exit(ok ? 0 : 1)
        """.trimIndent()
    }
}
