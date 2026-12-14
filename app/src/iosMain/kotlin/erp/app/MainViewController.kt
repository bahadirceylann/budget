package erp.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import platform.UIKit.UIViewController
import kotlin.time.Clock
import erp.core.text.tr

/** Açık uygulama durumu; Dosyalar'dan "Budget ile aç" denince dosya buraya iletilir. */
internal var current: AppState? = null
private var pendingOpen: String? = null
private var pendingExpense: ((AppState) -> Unit)? = null
private var pdfBridge: PdfTextBridge? = null
private var shotBridge: ScreenshotBridge? = null

/**
 * iOS giriş noktası (Swift tarafındaki ContentView bunu çağırır). [gcm]: CryptoKit köprüsü (Swift'teki CryptoKitGcm).
 * Veriler uygulamanın kendi klasöründe tek dosyada durur: anahtarı Keychain'de olan AES-GCM ile şifreli, üstüne
 * Veri Koruması (cihaz kilitliyken okunamaz). Mac'ten .erpyedek ile gelir.
 */
@OptIn(kotlin.experimental.ExperimentalObjCName::class)
@kotlin.native.ObjCName("MainViewController")
fun MainViewController(gcm: AesGcmBridge, pdf: PdfTextBridge, shots: ScreenshotBridge, keychain: KeychainBridge): UIViewController = ComposeUIViewController {
    pdfBridge = pdf
    shotBridge = shots
    val state = remember {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val cipher = DataFileCipher(IosCrypto(gcm), IosKeychain(keychain))
        // Ekstre dosyaları okunurken cipher.wasPlain değişir; ana dosyanınki ayrıca tutulur
        var mainWasPlain = false
        val store = PayloadStore(
            read = { IosFiles.readBytesOrNull(IosFiles.dataFile)?.let(cipher::decode).also { mainWasPlain = cipher.wasPlain } },
            write = { IosFiles.writeProtected(IosFiles.dataFile, cipher.encode(it)) },
            now = ::nowStamp,
            preserveCorrupt = {
                // Ham dosya (eski sürümlerde şifresiz): Dosyalar'da görünen Documents'a değil, uygulamanın kendi klasörüne (Veri Koruması ile)
                "kurtarilan-veri-${nowStamp().replace(':', '-')}.json".takeIf { IosFiles.copyToRecovery(IosFiles.dataFile, it) }
            },
            uiPrefs = object : Prefs {
                private val defaults get() = platform.Foundation.NSUserDefaults.standardUserDefaults
                override fun get(key: String) = defaults.stringForKey("ui.$key")
                override fun set(key: String, value: String?) =
                    if (value == null) defaults.removeObjectForKey("ui.$key") else defaults.setObject(value, "ui.$key")
            },
            blobs = object : PayloadStore.BlobStore {
                override fun names() = IosFiles.listBlobs()
                override fun read(name: String) = cipher.decode(IosFiles.readBytes(IosFiles.statementsDir + "/" + name))
                override fun write(name: String, content: String) = IosFiles.writeProtected(IosFiles.statementsDir + "/" + name, cipher.encode(content))
                override fun delete(name: String) = IosFiles.remove(IosFiles.statementsDir + "/" + name)
            },
        )
        // Eski sürümün şifresiz dosyası hemen şifreli biçimde yeniden yazılır
        if (mainWasPlain) store.rewrite()
        val backup = MobileBackup(
            store, BackupFormat(IosCrypto(gcm)), ::nowStamp,
            pick = IosPicker::pick,
            readFile = IosFiles::readBytes,
            saveFile = { name, bytes -> (IosFiles.documents + "/" + name).also { IosFiles.writeProtected(it, bytes) } },
            folderLabel = "Dosyalar › Bu iPhone'da › Budget",
            discard = IosFiles::discardTransient,
        )
        AppState(
            today, store.userData, persist = store::saveUserData,
            initialTheme = store.get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            saveTheme = { store.set("theme", it.name) },
            store = store, backup = backup, prefs = store,
            lock = IosLock(),
        ).apply {
            // Yapay zekâ anahtarı veri anahtarıyla şifreli ayrı dosyada; istekler NSURLSession ile
            ai = AiService(CipherAiKeyStore(cipher,
                read = { IosFiles.readBytesOrNull(IosFiles.aiKeyFile) },
                write = { b -> if (b == null) IosFiles.remove(IosFiles.aiKeyFile) else IosFiles.writeProtected(IosFiles.aiKeyFile, b) },
            )) { key -> IosAiTransport(key) }
            addAll(store.statements)
            val open: () -> Unit = { IosPicker.pickMany { openFiles(this, it) } }
            // Hatırlatmalar iOS'un yerel bildirimleriyle önceden zamanlanır (uygulama kapalıyken de gelir)
            systemNotifications = true
            remindersWhileClosed = true
            touchScreen = true
            // Geri yüklenen yedeğin tema / dili Ayarlar uygulamasına hemen yazılır: öne gelişte eski değer geri çekilmesin
            onRestored = { IosSettings.push(this) }
            importStatements = open
            importCsv = open
            importScreenshots = {
                shots.pick(ScreenshotReceiver { dumps, images -> files.openImages(this, images, dumps) })
            }
            saveTextFile = { suggestedName, content ->
                runCatching {
                    val path = IosFiles.documents + "/" + suggestedName
                    IosFiles.writeProtected(path, content.encodeToByteArray())
                    notify(tr("Dosyalar › Budget klasörüne kaydedildi: $suggestedName", "Saved to Files › Budget: $suggestedName"))
                    IosPicker.share(path)
                }.onFailure { notify(tr("Dışa aktarılamadı: ${it.message}", "Could not export: ${it.message}")) }
            }
            store.recoveredAs?.let { notify(tr("Veri dosyası okunamadı; kopyası uygulamanın kendi klasöründe $it olarak korundu.", "Could not read the data file; a copy was kept in the app's private folder as $it.")) }
            store.writeBlocked?.let(::notify)
            store.unreadableStatements.takeIf { it > 0 }?.let { n ->
                notify(tr("$n ekstre dosyası okunamadı; dosyalara dokunulmadı.", "$n statement files could not be read; they were left untouched."))
            }
            current = this
            pendingOpen?.let { openFiles(this, listOf(it)); pendingOpen = null }
            pendingExpense?.let { it(this); pendingExpense = null }
        }
    }
    LaunchedEffect(Unit) { IosSettings.pull(state); IosSettings.observe(state); IosLifecycle.observe(state) }
    // Veriler, dil, tarih ya da gizlilik değişince bekleyen hatırlatmalar yeniden kurulur
    LaunchedEffect(state.data, state.statementRevision, state.remindersEnabled, state.language, state.today, state.hideAmounts, state.lockEnabled) {
        IosReminders.reschedule(state)
    }
    LaunchedEffect(state.theme) { IosSystemUi.applyTheme(state.theme) }
    // Kısayollar › Harcama Ekle'nin "Hangi kart?" listesi (Swift'teki CardQuery okur)
    LaunchedEffect(state.statements.size, state.statementRevision, state.cardLabels) {
        // Satır başına "GARANTI-1234<TAB>Garanti BBVA •1234"; düz metin, her sürümde özellik listesi (plist) olarak yazılabilir
        platform.Foundation.NSUserDefaults.standardUserDefaults.setObject(
            state.quickExpenseCards().joinToString("\n") { (key, name) -> "$key\t$name" }, forKey = "budget.cards")
    }
    // Ayarlar › Budget sayfası uygulamadaki seçimleri göstersin
    LaunchedEffect(state.language, state.theme, state.hideAmounts) { IosSettings.push(state) }
    App(state)
}

/** Dosyalar uygulamasından ya da paylaşım menüsünden gelen dosya (Swift'teki onOpenURL çağırır). */
fun openExternalFile(path: String) {
    val s = current
    if (s == null) pendingOpen = path else openFiles(s, listOf(path))
}

/** Swift tarafı gelen dosyayı uygulamaya kopyalayamadı (onOpenURL). */
fun openExternalFileFailed(name: String, reason: String) {
    current?.notify(tr("$name açılamadı: $reason", "Could not open $name: $reason"))
}

/**
 * Kısayollar › "Harcama Ekle" (Swift'teki AddExpenseIntent çağırır). [category]: SpendCategory adı ("FOOD"),
 * [cardKey]: Kısayollar'da seçilen kart ("GARANTI-1234"); boşsa seçilmemiş sayılır. Uygulama henüz açılmadıysa açılınca eklenir.
 */
fun quickExpense(amount: Double, description: String, category: String, cardKey: String) {
    val add: (AppState) -> Unit = { s ->
        s.addQuickExpense(
            erp.core.model.Money(kotlin.math.round(amount * 100).toLong()), description,
            erp.core.budget.SpendCategory.entries.firstOrNull { it.name == category },
            cardKey.ifBlank { null },
        )
    }
    val s = current
    if (s == null) pendingExpense = add else add(s)
}

/**
 * Seçilen dosyalar (PDF, Excel, CSV, fotoğraf, yedek) içerikten tanınıp arka planda okunur (ortak kod: [FileImporter]).
 * Fotoğraflar ve taranmış PDF'ler cihazda Vision ile okunur.
 */
private val files = FileImporter(
    pdfTexts = { pdfBridge?.let { b -> b::texts } },
    readBytes = IosFiles::readBytesOrNull,
    discard = IosFiles::discardTransient,
    ocrPdf = { path -> pdfBridge?.ocr(path).orEmpty() },
    ocrImage = { path -> shotBridge?.read(path) },
    aiImage = { bytes -> shotBridge?.jpeg(bytes.toNSData())?.let { erp.core.ai.OpenRouter.Part.Image(it.toByteArray(), "image/jpeg") } },
)

private fun openFiles(state: AppState, paths: List<String>) = files.open(state, paths)
