package erp.android

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import erp.app.App
import erp.app.AppState
import erp.app.BackupFormat
import erp.app.DataFileCipher
import erp.app.LocalSystemBars
import erp.app.MobileBackup
import erp.app.FileImporter
import erp.app.PayloadStore
import erp.app.Prefs
import erp.app.ThemeMode
import erp.app.ui.loadAndroidFonts
import erp.core.text.tr
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import java.io.File
import kotlin.time.Clock

/**
 * Android giriş noktası. Veriler uygulamanın özel klasöründe durur: ana dosya ve ekstre başına dosyalar, anahtarı
 * Android Keystore ile sarılı AES-GCM ile şifreli. Dosyalar sistemin belge seçicisiyle (SAF) alınır ve kaydedilir.
 */
class MainActivity : ComponentActivity() {
    private var state: AppState? = null
    private var visible = false

    /**
     * Sistemin dosya penceresi (seçme / kaydetme) açık: etkinlik durur ama kullanıcı uygulamadan ayrılmadı.
     * Bu sırada kilitlenmez; yoksa her dosya seçiminden sonra yeniden doğrulama istenirdi (iOS'ta pencere uygulamanın içinde açılır).
     */
    private var inSystemPicker = false

    /** Seçilen belgelerin uygulamanın önbelleğine alınan kopyaları. */
    private var onPicked: ((List<String>) -> Unit)? = null
    private val openDocs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        inSystemPicker = false
        val cb = onPicked.also { onPicked = null } ?: return@registerForActivityResult
        val paths = uris.mapNotNull { u -> runCatching { copyToCache(u) }.getOrNull() }
        if (paths.size < uris.size) state?.notify(tr("Seçilen dosyalardan bazıları okunamadı.", "Some of the chosen files could not be read."))
        if (paths.isNotEmpty()) cb(paths)
    }

    /** Kaydedilecek içerik; kullanıcı yeri seçince yazılır. */
    private var pendingSave: Pair<String, ByteArray>? = null
    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        inSystemPicker = false
        val (name, bytes) = pendingSave.also { pendingSave = null } ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
            .onSuccess { state?.notify(tr("Kaydedildi: $name", "Saved: $name")) }
            .onFailure { state?.notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
    }

    /** PDF ekstre okuyucu (PDFBox); ilk PDF'te hazırlanır. */
    private val pdf by lazy { AndroidPdf(this) }

    /** Seçilen ya da başka uygulamadan gelen dosyalar (iOS ile ortak kod). */
    private val files by lazy {
        // Fotoğraflar cihazda okunamaz (OCR yok); yapay zekâ anahtarı varsa modele küçültülüp gönderilir
        FileImporter(pdfTexts = { pdf::texts }, readBytes = { p -> File(p).takeIf { it.exists() }?.readBytes() }, discard = ::discard, aiImage = ::imageForAi)
    }

    /** Uygulama hazır olmadan gelen dosyalar ("Budget ile aç" / Paylaş). */
    private var pendingOpen: List<String> = emptyList()

    /** Android 13+ bildirim izni; iOS'taki gibi yalnızca ilk hatırlatma kurulurken bir kez sorulur. */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) state?.let(::rescheduleReminders)
    }

    /** [ask]: izin sorulabilir mi (uygulama önde ve kilit açık; kilit penceresiyle üst üste binmesin). */
    private fun rescheduleReminders(s: AppState, ask: Boolean = visible && !s.locked) {
        val list = s.upcomingReminders()
        AndroidReminders.reschedule(this, list)
        if (!ask || list.isEmpty() || !AndroidReminders.needsPermission(this)) return
        val p = getSharedPreferences("reminders", MODE_PRIVATE)
        if (p.getBoolean("asked", false)) return
        p.edit().putBoolean("asked", true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** "Budget ile aç" ya da Paylaş ile gelen dosyalar uygulamanın önbelleğine kopyalanıp açılır. */
    private fun handleIntent(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE ->
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        val paths = uris.mapNotNull { u -> runCatching { copyToCache(u) }.getOrNull() }
        if (paths.size < uris.size) state?.notify(tr("Gelen dosyalardan bazıları okunamadı.", "Some of the received files could not be read."))
        if (paths.isEmpty()) return
        val s = state
        if (s == null) pendingOpen = pendingOpen + paths else files.open(s, paths)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun pick(multiple: Boolean, onResult: (List<String>) -> Unit) {
        onPicked = { onResult(if (multiple) it else it.take(1)) }
        inSystemPicker = true
        openDocs.launch(arrayOf("*/*"))
    }

    private fun saveAs(name: String, bytes: ByteArray) = runOnUiThread {
        pendingSave = name to bytes
        inSystemPicker = true
        createDoc.launch(name)
    }

    private fun copyToCache(uri: Uri): String {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }?.replace('/', '_') ?: "dosya"
        val dir = File(cacheDir, "secilen").apply { mkdirs() }
        val target = File(dir, name)
        contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
        return target.path
    }

    private fun discard(path: String) {
        if (isTransient(path)) File(path).delete()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Son uygulamalar ekranındaki küçük resimde bakiyeler görünmesin
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        loadAndroidFonts(assets)
        // Yeniden oluşturulan etkinlikte (süreç sonlandırılıp geri dönülünce) aynı dosya ikinci kez açılmasın
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val state = remember { createState() }
            // Kilit ya da "tutarları gizle" açıkken ekran görüntüsü / kayıt ve küçük resim engellenir
            LaunchedEffect(state) {
                snapshotFlow { state.lockEnabled || state.hideAmounts }.collect { secure ->
                    if (secure) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            // Veriler, dil, tarih ya da gizlilik değişince bekleyen hatırlatmalar yeniden kurulur (iOS'taki gibi)
            LaunchedEffect(state.data, state.statementRevision, state.remindersEnabled, state.language, state.today, state.hideAmounts, state.lockEnabled, state.locked) {
                rescheduleReminders(state)
            }
            // Sistem geri hareketi / tuşu: önce açık pencere, sonra önceki sayfa
            BackHandler(enabled = state.canGoBack) { state.back() }
            // Durum ve gezinme çubuğu simgeleri uygulamanın temasına (sistemin değil) uysun
            CompositionLocalProvider(LocalSystemBars provides { dark ->
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }) { App(state) }
        }
    }

    private fun createState(): AppState {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val file = File(filesDir, "budget-veri.json")
        val statementsDir = File(filesDir, "ekstreler")
        val now = { java.time.LocalDateTime.now().withNano(0).toString() }
        val cipher = DataFileCipher(AndroidCrypto, AndroidKeyStore(File(filesDir, "veri-anahtari.bin")))
        var mainWasPlain = false
        val store = PayloadStore(
            read = { if (file.exists()) cipher.decode(file.readBytes()).also { mainWasPlain = cipher.wasPlain } else null },
            write = { text -> writeAtomically(file, cipher.encode(text)) },
            now = now,
            preserveCorrupt = {
                val name = "kurtarilan-veri-${now().replace(':', '-')}.json"
                runCatching { file.copyTo(File(filesDir, name)) }.map { name }.getOrNull()
            },
            // Arayüz tercihleri (tema, filtre, dil…) her değişimde tüm veri dosyasını yeniden yazmasın
            uiPrefs = object : Prefs {
                private val sp = getSharedPreferences("ui-prefs", MODE_PRIVATE)
                override fun get(key: String) = sp.getString(key, null)
                override fun set(key: String, value: String?) {
                    sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
                }
            },
            blobs = object : PayloadStore.BlobStore {
                override fun names(): List<String> = statementsDir.list()?.filter { it.endsWith(".bin") }.orEmpty()
                override fun read(name: String) = cipher.decode(File(statementsDir, name).readBytes())
                override fun write(name: String, content: String) = writeAtomically(File(statementsDir, name), cipher.encode(content))
                override fun delete(name: String) { File(statementsDir, name).let { check(!it.exists() || it.delete()) { "silinemedi" } } }
            },
        )
        // Eski sürümün şifresiz dosyası hemen şifreli biçimde yeniden yazılır
        if (mainWasPlain) store.rewrite()
        val backup = MobileBackup(
            store, BackupFormat(AndroidCrypto), now,
            pick = { cb -> runOnUiThread { pick(multiple = false) { it.firstOrNull()?.let(cb) } } },
            readFile = { File(it).readBytes() },
            saveFile = { name, bytes ->
                // Uygulamanın kendi klasörüne bir kopya; elle alınan yedek için kullanıcıya nereye kaydedileceği de sorulur
                val f = File(File(filesDir, "yedekler"), name)
                writeAtomically(f, bytes)
                if (name.startsWith("Budget yedek")) saveAs(name, bytes)
                f.path
            },
            folderLabel = tr("uygulama klasörü", "the app folder"),
            discard = ::discard,
            saveHint = {
                tr("Ekstreler, abonelikler, faturalar, kişiler ve kart adları tek bir şifreli dosyaya yazılır. Nereye kaydedileceğini (İndirilenler, Google Drive…) siz seçersiniz; Mac'teki uygulamada da bu parolayla açılır.",
                    "Statements, subscriptions, bills, people and card names are written to a single encrypted file. You choose where to save it (Downloads, Google Drive…); it opens with this password in the Mac app too.")
            },
            restoreHint = {
                tr("Mac'teki uygulamadan ya da başka bir telefondan aldığınız .erpyedek dosyasını seçin; her şey bu cihaza gelir.",
                    "Choose an .erpyedek file from the Mac app or another phone; everything comes to this device.")
            },
        )
        return AppState(
            today, store.userData, persist = store::saveUserData,
            initialTheme = store.get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            saveTheme = { store.set("theme", it.name) },
            store = store, backup = backup, prefs = store,
            lock = AndroidLock { this },
        ).apply {
            // Yapay zekâ anahtarı veri anahtarıyla şifreli ayrı dosyada (yedeğe girmez)
            val aiKey = File(filesDir, "yz-anahtari.bin")
            ai = erp.app.AiService(erp.app.CipherAiKeyStore(cipher,
                read = { aiKey.takeIf { it.exists() }?.readBytes() },
                write = { b -> if (b == null) aiKey.delete() else writeAtomically(aiKey, b) },
            )) { key -> AndroidAiTransport(key) }
            addAll(store.statements)
            // Hatırlatmalar alarm servisiyle önceden zamanlanır (uygulama kapalıyken de gelir)
            systemNotifications = true
            remindersWhileClosed = true
            touchScreen = true
            // Birden çok PDF ekstre aynı anda seçilebilir
            val open: () -> Unit = { pick(multiple = true) { paths -> files.open(this, paths) } }
            importStatements = open
            importCsv = open
            saveTextFile = { suggestedName, content -> saveAs(suggestedName, content.toByteArray()) }
            store.recoveredAs?.let { notify(tr("Veri dosyası okunamadı; kopyası uygulama klasöründe $it olarak korundu.", "Could not read the data file; a copy was kept in the app folder as $it.")) }
            store.writeBlocked?.let(::notify)
            store.unreadableStatements.takeIf { it > 0 }?.let { n ->
                notify(tr("$n ekstre dosyası okunamadı; dosyalara dokunulmadı.", "$n statement files could not be read; they were left untouched."))
            }
            // İlk kompozisyon etkinlik öne geldikten sonra kurulur: açılıştaki doğrulama burada başlatılır
            if (locked) unlockRequest++
            this@MainActivity.state = this
            pendingOpen.takeIf { it.isNotEmpty() }?.let { files.open(this, it); pendingOpen = emptyList() }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!visible) {
            visible = true
            state?.let {
                // Uygulama günlerce arka planda kalmış olabilir
                it.refreshToday(Clock.System.todayIn(TimeZone.currentSystemDefault()))
                if (it.locked) it.unlockRequest++
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Sistem kilit penceresi de etkinliği durdurmaz (yalnızca duraklatır): kilit yalnızca gerçekten arka plana geçince
        if (!isChangingConfigurations && !inSystemPicker) {
            visible = false
            state?.let {
                if (it.lockEnabled && it.lock != null) it.locked = true
                rescheduleReminders(it, ask = false)
            }
        }
    }
}
