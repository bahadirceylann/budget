package erp.app

import androidx.compose.material3.MaterialTheme
import erp.core.text.tr
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import erp.app.ui.ErpTheme
import erp.app.ui.LogoPainter
import kotlinx.datetime.toKotlinLocalDate
import java.awt.FileDialog
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.awt.Frame
import java.io.File
import erp.core.pdf.PdfTextExtractor

fun main() {
    System.setProperty("apple.awt.application.name", "Budget")
    application {
        val opened = remember { runCatching { DesktopData.open() }.onFailure { it.printStackTrace() }.onSuccess { System.err.println("Veri dosyası açıldı: ${it.store.statements.size} ekstre") } }
        // Pencere boyutu ve konumu hatırlanır
        val savedSize = remember {
            opened.getOrNull()?.uiPrefs?.get("window")?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
        }
        // Klavye kısayolları ve etkinlik pencere düzeyinde yakalanır; durum pencere oluşunca buraya konur (genel değişken değil)
        var currentState by remember { mutableStateOf<AppState?>(null) }
        val windowState = rememberWindowState(size = savedSize?.let { DpSize(it[0].dp, it[1].dp) } ?: DpSize(1440.dp, 920.dp))
        Window(
            // Her değişiklik anında diske yazılır; kapatırken ayrıca yapılacak bir şey yok
            onCloseRequest = ::exitApplication,
            title = "Budget",
            icon = LogoPainter,
            state = windowState,
            // Klavyeyle yazmak da etkinliktir: yalnızca fareye bakılsaydı uzun bir not yazarken uygulama kilitlenirdi
            onPreviewKeyEvent = { e -> currentState?.touch(); opened.getOrNull()?.let { _ -> currentState?.let { handleShortcut(it, e) } } ?: false },
        ) {
            val data = opened.getOrElse { e ->
                ErpTheme { Text(tr("Veriler açılamadı: ${e.message}", "Could not open data: ${e.message}"), style = MaterialTheme.typography.titleMedium) }
                return@Window
            }
            val store = data.store
            val backup = remember { BackupManager(store, DesktopData.appDir).also { it.parent = window } }
            val state = remember {
                AppState(
                    java.time.LocalDate.now().toKotlinLocalDate(), store.userData, persist = store::saveUserData,
                    initialTheme = store.get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
                    saveTheme = { store.set("theme", it.name) },
                    store = store,
                    backup = backup,
                    prefs = store,
                    lock = TouchIdLock(DesktopData.appDir).takeIf { System.getProperty("os.name").lowercase().contains("mac") },
                ).apply {
                    ai = data.aiService()
                    addAll(store.statements)
                    data.notices.takeIf { it.isNotEmpty() }?.let { notify(it.joinToString(" ")) }
                }
            }
            currentState = state
            // PDF, Excel, CSV, ekran görüntüsü ve yedek dosyaları mobildekiyle aynı ortak okuyucudan geçer
            // (görüntüler yalnızca yapay zekâyla okunur: masaüstünde cihazda OCR yok)
            val importer = remember {
                FileImporter(
                    pdfTexts = { { path -> listOf(PdfTextExtractor.extract(File(path))) } },
                    readBytes = { path -> File(path).takeIf { it.isFile }?.readBytes() },
                    discard = {},
                    aiImage = ::imageForAi,
                )
            }
            fun importFiles(files: List<File>) {
                // Kilitliyken bırakılan dosya reddedilir (kilidin arkasında veri değiştirilemesin)
                if (state.locked || files.isEmpty()) return
                importer.open(state, files.map { it.absolutePath })
            }
            state.importStatements = { importFiles(pickPdfs(window)) }
            state.importCsv = { Files.pickTable(window)?.let { importFiles(listOf(it)) } }
            state.saveTextFile = { name, content ->
                runCatching { Files.save(window, tr("Dışa aktar", "Export"), name, content) }
                    .onSuccess { f -> if (f != null) state.notify(tr("Kaydedildi: ${f.name}", "Saved: ${f.name}")) }
                    .onFailure { state.notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
            }
            // PDF'leri pencereye sürükleyip bırakarak yükleme
            remember {
                window.contentPane.dropTarget = object : DropTarget() {
                    @Synchronized
                    override fun drop(e: DropTargetDropEvent) {
                        // Kilitliyken bırakılan dosya reddedilir (kilidin arkasında veri değiştirilemesin)
                        if (state.locked) { e.rejectDrop(); return }
                        e.acceptDrop(DnDConstants.ACTION_COPY)
                        @Suppress("UNCHECKED_CAST")
                        val files = runCatching { e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File> }.getOrDefault(emptyList())
                        e.dropComplete(true)
                        java.awt.EventQueue.invokeLater { importFiles(files) }
                    }
                }
                true
            }
            // Haftalık otomatik yedek: açılışta arka planda, gerekiyorsa
            LaunchedEffect(Unit) {
                val written = runCatching { backup.autoBackupIfDue() }
                written.onSuccess { f -> if (f != null) { state.refreshBackupStatus(); state.notify(tr("Otomatik yedek alındı: ${f.name}", "Automatic backup taken: ${f.name}")) } }
                    .onFailure { state.notify(tr("Otomatik yedek alınamadı: ${it.message}", "Automatic backup failed: ${it.message}")) }
            }
            // Pencere boyutunu kaydet; hatırlatma bildirimleri ve boşta kalınca kilit
            LaunchedEffect(Unit) {
                // Sürüklerken her pikselde dosyaya yazmasın: boyut yarım saniye sabit kalınca bir kez, arka planda
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                snapshotFlow { windowState.size }
                    .filter { it.width.value > 0 }
                    .debounce(500)
                    .distinctUntilChanged()
                    .collect { sz ->
                        withContext(Dispatchers.IO) { bestEffort { data.uiPrefs.set("window", "${sz.width.value.toInt()}x${sz.height.value.toInt()}") } }
                    }
            }
            LaunchedEffect(Unit) {
                while (true) {
                    if (!state.locked) state.pendingReminders().forEach { (_, text) -> withContext(Dispatchers.IO) { Notifier.show(tr("Budget · ödeme hatırlatması", "Budget · payment reminder"), text) } }
                    repeat(60) { delay(60_000); state.lockIfIdle() }
                }
            }
            App(state)
        }
    }
}

private fun pickPdfs(parent: Frame): List<File> {
    val dialog = FileDialog(parent, tr("Ekstre (PDF / Excel / CSV), ekran görüntüsü ya da yedek (.erpyedek) seçin", "Choose a statement (PDF / Excel / CSV), a screenshot or a backup (.erpyedek)"), FileDialog.LOAD).apply {
        isMultipleMode = true
        setFilenameFilter { _, name -> name.lowercase().let { n -> listOf(".pdf", ".csv", ".tsv", ".txt", ".xlsx", ".xls", ".htm", ".html", ".erpyedek", ".png", ".jpg", ".jpeg").any(n::endsWith) } }
        isVisible = true
    }
    return dialog.files.toList()
}

/** Görüntüyü modele gidecek boyuta getirir: uzun kenar en fazla 2000 px, JPEG. Okunamazsa null (ham bayt denenir). */
internal fun imageForAi(bytes: ByteArray): erp.core.ai.OpenRouter.Part.Image? = runCatching {
    val src = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes)) ?: return null
    val scale = minOf(1.0, 2000.0 / maxOf(src.width, src.height))
    val w = (src.width * scale).toInt().coerceAtLeast(1)
    val h = (src.height * scale).toInt().coerceAtLeast(1)
    val out = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
    out.createGraphics().apply {
        setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        color = java.awt.Color.WHITE
        fillRect(0, 0, w, h)
        drawImage(src, 0, 0, w, h, null)
        dispose()
    }
    val buf = java.io.ByteArrayOutputStream()
    val writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next()
    val param = writer.defaultWriteParam.apply { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.85f }
    javax.imageio.ImageIO.createImageOutputStream(buf).use { ios -> writer.output = ios; writer.write(null, javax.imageio.IIOImage(out, null, null), param) }
    writer.dispose()
    erp.core.ai.OpenRouter.Part.Image(buf.toByteArray(), "image/jpeg")
}.getOrNull()
