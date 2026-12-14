package erp.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import erp.app.ui.Ico
import erp.app.ui.fmt
import erp.core.analysis.latestPerCard
import erp.core.analysis.summary
import erp.core.budget.*
import erp.core.model.CardStatement
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.model.Money
import erp.core.model.sum
import erp.core.model.storageKey
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.minus
import erp.core.text.Language
import erp.core.text.L10n
import erp.core.text.tr

enum class Screen(private val trTitle: String, private val enTitle: String, val icon: ImageVector, val needsStatements: Boolean, val key: String) {
    OVERVIEW("Genel Bakış", "Overview", Ico.Overview, true, "1"),
    ASSISTANT("Asistan", "Assistant", Ico.Sparkle, false, ""),
    ASSETS("Varlıklarım", "My Assets", Ico.Briefcase, false, ""),
    TRANSACTIONS("İşlemler", "Transactions", Ico.Transactions, true, "2"),
    INTEREST("Faiz Analizi", "Interest", Ico.Percent, true, "3"),
    INSTALLMENTS("Taksitler", "Installments", Ico.Layers, true, "4"),
    STATEMENTS("Ekstreler", "Statements", Ico.Folder, false, "5"),
    PLAN("Aylık Bütçe", "Monthly Budget", Ico.Wallet, false, "6"),
    GOALS("Satın Alma Planı", "Purchase Plan", Ico.Target, false, ""),
    CALENDAR("Takvim", "Calendar", Ico.Calendar, false, "7"),
    STATS("İstatistik", "Statistics", Ico.Chart, true, "8"),
    SUBSCRIPTIONS("Abonelikler", "Subscriptions", Ico.Repeat, false, "9"),
    BILLS("Faturalar", "Bills", Ico.Receipt, false, "0"),
    SHOPPING("Alışveriş Listesi", "Shopping List", Ico.Cart, false, ""),
    /** Kenar çubuğunun en altında ayrı durur; sekme listesinde yer almaz. */
    SETTINGS("Ayarlar", "Settings", Ico.Settings, false, "");

    /** Başlık: her kelimenin baş harfi büyük, açık dile göre. */
    val title get() = tr(trTitle, enTitle)
}

/** Varlıklarım sayfasının alt sekmeleri. */
enum class AssetsPage(private val trTitle: String, private val enTitle: String, val icon: ImageVector) {
    ACCOUNTS("Hesaplar", "Accounts", Ico.Building), INVESTMENTS("Yatırımlar", "Investments", Ico.Chart),
    CASH("Nakit", "Cash", Ico.Coins), SALES("Satılacaklar", "For Sale", Ico.Tag);

    val title get() = tr(trTitle, enTitle)
}

/** Ayarlar sayfasının alt sayfaları. */
enum class SettingsPage { MAIN, DATA, NOTIFICATIONS, ABOUT }

/** Uygulama kilidi (masaüstünde Touch ID / Mac parolası). [authenticate] engelleyicidir; arka planda çağrılmalı. */
interface AppLock {
    fun available(): Boolean
    fun authenticate(reason: String): Boolean
    /** Doğrulama yolu, cümle içinde: "Touch ID ya da Mac parolası", "Face ID ya da iPhone parolası". */
    val method: String get() = tr("Touch ID ya da Mac parolası", "Touch ID or your Mac password")
    /** Ne zaman sorulduğu, cümle içinde ("açılışta ve 10 dakika işlem yapılmayınca"). */
    val whenAsked: String get() = tr("açılışta ve 10 dakika işlem yapılmayınca", "at launch and after 10 minutes idle")
    /** Doğrulama bu cihazda kullanılamıyorsa gösterilecek açıklama. */
    val unavailableHint: String get() = tr(
        "Bu Mac'te Touch ID / parola doğrulaması kullanılamıyor (Xcode komut satırı araçları gerekli: xcode-select --install).",
        "Touch ID / password verification is not available on this Mac (Xcode command line tools needed: xcode-select --install).")
}

/**
 * Sonucu önemsenmeyen (en iyi çaba) iş: hata bilerek yok sayılır (ör. son açık sayfanın ya da pencere boyutunun
 * hatırlanması). Kullanıcının bilmesi gereken kayıt hataları için kullanılmaz.
 */
internal inline fun bestEffort(block: () -> Unit) {
    try { block() } catch (_: Throwable) { }
}

/** Dil, Compose durumu olarak: [tr] okuyan metinler dil değişince yeniden çizilir (denetim raporu 3.3). */
internal object ObservableLanguage : erp.core.text.LanguageHolder {
    override var value by mutableStateOf(Language.TURKISH)
}

/** Kalıcı ayar yazımı: başaramazsa [notify] ile kullanıcıya söylenir (değer ekranda değişip sonra eskiye dönmesin). */
internal inline fun persistOrNotify(notify: (String) -> Unit, block: () -> Unit): Boolean = runCatching(block)
    .onFailure { notify(tr("Ayar kaydedilemedi: ${it.message}", "Setting could not be saved: ${it.message}")) }
    .isSuccess

/** Basit anahtar-değer ayarları (masaüstünde şifreli veritabanının meta tablosu). */
interface Prefs {
    fun get(key: String): String? = null
    fun set(key: String, value: String?) {}
}

enum class ThemeMode(private val trLabel: String, private val enLabel: String) {
    SYSTEM("Sistem", "System"), LIGHT("Açık", "Light"), DARK("Koyu", "Dark");

    val label get() = tr(trLabel, enLabel)
}

/** Ekstrelerin kalıcı deposu (masaüstünde şifreli veritabanı). */
interface StatementStore {
    data class Info(val importedAt: String, val parserVersion: Int, val outdated: Boolean)
    fun info(): Map<String, Info> = emptyMap()
    /** Siler ve geri alabilmek için ham metni döner. */
    fun delete(st: CardStatement): String? = null
    /** Ham metinden yeniden kaydeder (geri alma). */
    fun restore(raw: String): CardStatement? = null
    fun reparse(st: CardStatement): CardStatement? = null
    fun cardLabels(): Map<String, String> = emptyMap()
    fun setCardLabel(cardKey: String, label: String?) {}
    /** Kartın elle seçilmiş durumu: "active" / "inactive"; kayıt yoksa otomatik. */
    fun cardStates(): Map<String, String> = emptyMap()
    fun setCardState(cardKey: String, state: String?) {}
}

/** Yedekleme (masaüstünde dosya + Anahtar Zinciri). */
interface BackupService {
    /** [mobile]: telefonda otomatik yedek, klasör seçimi ve parola hatırlama yok; yedek Dosyalar'daki uygulama klasörüne yazılır. */
    data class Status(
        val lastBackup: String?, val autoEnabled: Boolean, val folder: String, val hasSavedPassword: Boolean, val mobile: Boolean = false,
        /** Platforma özgü açıklamalar (Android); null ise iOS metni gösterilir. */
        val saveHint: String? = null, val restoreHint: String? = null,
    )
    data class Restored(val statements: List<CardStatement>, val data: UserData, val labels: Map<String, String>,
                        val states: Map<String, String>, val summary: String, val theme: ThemeMode? = null,
                        val language: Language? = null)
    fun status(): Status
    /**
     * Kaydetme penceresi açar; [password] null ise kayıtlı parola kullanılır. Kaydedilen yolu ya da (vazgeçildiyse) null döner.
     * Arayüz iş parçacığından çağrılır; parola türetme (PBKDF2), şifreleme ve dosya yazımı arka planda yapılır.
     */
    suspend fun backupNow(password: CharArray?, remember: Boolean): String?
    fun setAuto(enabled: Boolean)
    fun chooseFolder(): String?
    fun forgetPassword()
    /** Dosya seçiciyi açar; seçilen dosyanın yolunu [onPicked] ile verir (iOS'ta seçici eşzamansızdır). */
    fun pickBackupFile(onPicked: (String) -> Unit)
    fun restore(path: String, password: CharArray): Restored
    /**
     * Toplu silmeden önce mevcut verilerin şifreli yedeği (kayıtlı yedek parolasıyla). Parola kayıtlı değilse ya da
     * platform desteklemiyorsa null; yazılan dosyanın adını döner.
     */
    fun safetyCopyBeforeDelete(): String? = null
}

fun CardStatement.id() = storageKey()

/** Hangi sayfada olunursa olunsun açılabilen pencereler. */
sealed interface Dialog {
    data class SubscriptionForm(val existing: Subscription?) : Dialog
    data class BillForm(val bill: Bill, val isNew: Boolean) : Dialog
    data object AddPerson : Dialog
    /** [personId] null ise pencerede kişi seçilir. */
    data class Settle(val personId: String?) : Dialog
    data object Palette : Dialog
    /** [restorePath] verilirse pencere doğrudan o dosyayı geri yükleme adımında açılır. */
    data class Backup(val restorePath: String? = null) : Dialog
    data class IncomeForm(val existing: Income?) : Dialog
    /**
     * CSV içe aktarma önizlemesi: dosya adı ve içeriği (Excel ve tanınmayan bankanın PDF'i de CSV'ye çevrilip gelir).
     * [note]: dosyanın nasıl okunduğunu anlatan açıklama.
     */
    data class CsvImport(val fileName: String, val text: String, val note: String? = null) : Dialog
    data class CardPay(val statementId: String) : Dialog
    data object LockSetup : Dialog
    data class GoalForm(val existing: PurchaseGoal?, val preset: String = "") : Dialog
    data object Notifications : Dialog
    /**
     * Kartın henüz ekstreye girmemiş hareketleri: ekran görüntülerinden ya da (dosyadan, [fromFile]) bankanın
     * dönem içi işlem dökümünden okunanlar. Her görüntü / döküm için bir sonuç.
     */
    data class ScreenshotImport(val results: List<erp.core.parse.ScreenshotResult>, val fromFile: Boolean = false) : Dialog
    /** Verileri seçerek ya da tamamen silme. */
    data object DeleteData : Dialog
    data class AccountForm(val existing: BankAccount?) : Dialog
    /** Tüm hesap bakiyelerini tek ekranda güncelleme. */
    data object Balances : Dialog
    data class HoldingForm(val existing: Holding?) : Dialog
    data class CashForm(val kind: CashKind) : Dialog
    data class SaleForm(val existing: SaleItem?) : Dialog
    data class SaleSold(val itemId: String) : Dialog
    /** Yapay zekânın okuduğu, toplamı tutmayan ya da eksik alanı olan ekstre: kaydetmeden önce gösterilir. */
    data class AiStatement(val fileName: String, val reading: erp.core.ai.DocumentAi.Reading) : Dialog
    /** Fiş / fatura fotoğrafından okunan harcamalar: nakit ya da karta eklenir. */
    data class Receipts(val items: List<erp.core.ai.DocumentAi.Tx>) : Dialog
    /** Geri dönüşü zor işlemler için onay (ör. kartın tüm ekstrelerini silme). */
    data class Confirm(val title: String, val message: String, val confirmText: String, val action: () -> Unit) : Dialog
}

/** Ekranın altında beliren kısa bildirim; isteğe bağlı "Geri al" gibi bir eylem taşır. */
data class Notice(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null, val serial: Long = nextSerial()) {
    companion object { private var n = 0L; private fun nextSerial() = ++n }
}

const val STALE_DAYS = 50

/** Kısayollar'dan eklenen son harcamanın kartı (ayar anahtarı). */
const val QUICK_CARD = "quick_card"

class AppState(
    initialToday: LocalDate,
    initialData: UserData = UserData(),
    private val persist: (UserData) -> Unit = {},
    initialTheme: ThemeMode = ThemeMode.SYSTEM,
    private val saveTheme: (ThemeMode) -> Unit = {},
    val store: StatementStore = object : StatementStore {},
    val backup: BackupService? = null,
    val prefs: Prefs = object : Prefs {},
    val lock: AppLock? = null,
) {
    val statements = mutableStateListOf<CardStatement>()
    private var screenState = mutableStateOf(prefs.get("last_screen")?.let { n -> Screen.entries.firstOrNull { it.name == n } } ?: Screen.OVERVIEW)

    /** Açık sayfa; uygulama yeniden açıldığında aynı sayfadan devam edilir. */
    var screen: Screen
        get() = screenState.value
        set(v) {
            if (v == screenState.value) return
            screenState.value = v
            if (v != Screen.SETTINGS) settingsPage = SettingsPage.MAIN
            bestEffort { prefs.set("last_screen", v.name) }
        }

    /** Ayarlar içindeki alt sayfa (Veriler, Bildirim ayarları, Hakkında). Ayarlardan çıkınca sıfırlanır. */
    var settingsPage by mutableStateOf(SettingsPage.MAIN)

    private val inSettingsSubpage get() = screen == Screen.SETTINGS && settingsPage != SettingsPage.MAIN

    /** Geri gidilebilecek bir şey var mı: açık pencere, ayarların alt sayfası ya da genel bakış dışında bir sayfa. */
    val canGoBack get() = dialog != null || screen != Screen.OVERVIEW

    /** Geri tuşunun götüreceği sayfa: ayarların alt sayfasından ayarlara, başka her yerden genel bakışa. */
    val previousScreen get() = when {
        inSettingsSubpage -> Screen.SETTINGS
        screen != Screen.OVERVIEW -> Screen.OVERVIEW
        else -> null
    }

    /** Önce açık pencereyi kapatır; ayarların alt sayfasındaysa ayarlara, yoksa genel bakışa döner. İşlem yapıldıysa true. */
    fun back(): Boolean {
        if (dialog != null) { dialog = null; return true }
        if (inSettingsSubpage) { settingsPage = SettingsPage.MAIN; return true }
        if (screen == Screen.OVERVIEW) return false
        screen = Screen.OVERVIEW
        return true
    }

    /** Ayarların bir alt sayfasını açar (ör. kenar çubuğundaki yedek uyarısından Veriler). */
    fun openSettings(page: SettingsPage = SettingsPage.MAIN) { screen = Screen.SETTINGS; settingsPage = page }

    /** Kenar çubuğu daraltılmış mı (masaüstünde simge şeridi, telefonda gizli). */
    var sidebarCollapsed by mutableStateOf(runCatching { prefs.get("sidebar_collapsed") == "1" }.getOrDefault(false))
        private set

    fun toggleSidebar() {
        sidebarCollapsed = !sidebarCollapsed
        bestEffort { prefs.set("sidebar_collapsed", if (sidebarCollapsed) "1" else "0") }
    }
    var notice by mutableStateOf<Notice?>(null)
    var dialog by mutableStateOf<Dialog?>(null)
    /** Sırada bekleyen pencereler ([showDialogs]); açık pencere kapanınca sıradaki gelir. */
    val pendingDialogs = ArrayDeque<Dialog>()

    /** Yapay zekâ (belge okuma, asistan); platform kurar. Anahtar yoksa da nesne vardır ([AiService.hasKey]). */
    var ai: AiService? = null
    val assistant = AssistantSession()
    /** İşlemler sayfasının filtreleri; başka sayfalardan (ör. karta tıklayınca) da atanabilir. Boş küme = hepsi. */
    var cardFilters by mutableStateOf(emptySet<String>())
    var periodFilters by mutableStateOf(emptySet<String>())
    var cardLabels by mutableStateOf(store.cardLabels())
        private set
    var cardStates by mutableStateOf(store.cardStates())
        private set
    /** Ekstre ekleme/silme sonrası yükleme bilgilerini yenilemek için sayaç. */
    var statementRevision by mutableStateOf(0)
        private set

    /** Bugünün tarihi. Uygulama gün boyu açık kalabilir ya da günler sonra öne gelebilir: [refreshToday] günceller. */
    var today by mutableStateOf(initialToday)
        private set

    /** Gün değiştiyse tarihi ilerletir; tarihe bağlı önbellekli hesaplar (ekstre sürümüne bağlı olanlar) yenilenir. */
    fun refreshToday(now: LocalDate) {
        if (now == today) return
        today = now
        statementRevision++
    }
    var data by mutableStateOf(initialData)
        private set
    var theme by mutableStateOf(initialTheme)
        private set

    init { erp.app.ui.Privacy.hidden = runCatching { prefs.get("hide_amounts") == "1" }.getOrDefault(false) }

    /** Platform tarafı (masaüstünde dosya seçici) tarafından atanır. */
    var importStatements: () -> Unit = {}

    /** Platform hatırlatmaları sistem bildirimi olarak gösterebiliyor mu (şimdilik yalnızca masaüstü). */
    var systemNotifications: Boolean = true

    /** Dokunmatik platform mu (telefon): geri dönmek için kenar kaydırma var; masaüstünde dar pencerede geri düğmesi gösterilir. */
    var touchScreen: Boolean = false

    /** Hatırlatmalar önceden zamanlanıyor mu (uygulama kapalıyken de gelir; iOS). Değilse uygulama açıkken gösterilir. */
    var remindersWhileClosed: Boolean = false

    /** iOS: uygulamaya dönülünce kilit ekranı doğrulamayı yeniden başlatsın diye artırılır. */
    var unlockRequest by mutableStateOf(0)

    /** PDF ekstre okunabiliyor mu (telefonda henüz yok: ekstreler masaüstünde yüklenip yedekle taşınır). */
    var pdfImport: Boolean = true

    /**
     * Platform dosya seçici bağladı mı ([importStatements], [importCsv]). Bağlamadıysa (Android, şimdilik)
     * düğmeler gizlenir: basınca hiçbir şey olmayan düğme göstermektense hiç göstermemek.
     */
    var fileImport: Boolean = true

    /** Platform [saveTextFile]'ı bağladı mı; bağlamadıysa dışa aktarma düğmeleri gizlenir. */
    var fileExport: Boolean = true

    /**
     * Aktif kartların son ekstreleri: genel bakış, faiz ve taksit hesapları bunu kullanır.
     * CSV ile alınan hesap / kart dökümleri (Diğer) borç hesabına katılmaz; yalnızca harcama analizinde kullanılır.
     */
    val latest get() = latestAll.filter { isCardActive(it.cardKey()) }

    /** Pasif kartlar dahil tüm kredi kartlarının son ekstreleri. */
    val latestAll get() = statements.toList().filter { it.bank != erp.core.model.Bank.OTHER }.latestPerCard()

    /**
     * Elle seçim yoksa: kartın son ekstresi, yüklenen en yeni ekstreden [STALE_DAYS] günden eskiyse
     * kart kullanılmıyor (yenilenmiş / kapatılmış) sayılır ve toplamlara katılmaz.
     */
    fun isCardActive(cardKey: String): Boolean {
        cardStates[cardKey]?.let { return it != "inactive" }
        return !isCardStale(cardKey)
    }

    fun isCardStale(cardKey: String): Boolean {
        // Yalnızca gerçek kart ekstreleri karşılaştırılır: bugünkü bir CSV dökümü ya da güncel hareket
        // tüm kartları "eski" gösterip toplamlardan düşürmesin
        val newest = statements.filter { it.liveOf == null && it.bank != erp.core.model.Bank.OTHER }.maxOfOrNull { it.statementDate } ?: return false
        val cardLast = cardHistory(cardKey).maxOfOrNull { it.statementDate } ?: return false
        return erp.core.analysis.daysBetween(cardLast, newest) > STALE_DAYS
    }

    /** [active] null ise otomatiğe döner. */
    fun setCardActive(cardKey: String, active: Boolean?) {
        val v = active?.let { if (it) "active" else "inactive" }
        runCatching { store.setCardState(cardKey, v) }
            .onFailure { notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
            .onSuccess {
                cardStates = if (v == null) cardStates - cardKey else cardStates + (cardKey to v)
                // Bütçe, net varlık, rozet ve bildirim hesapları ekstre sürümüne göre önbelleklenir; kart kümesi değişti
                statementRevision++
                notify(when (active) { true -> tr("Kart aktif: toplamlara dahil", "Card active: included in totals"); false -> tr("Kart pasif: toplamlardan çıkarıldı", "Card inactive: removed from totals"); null -> tr("Kart durumu otomatik", "Card status automatic") })
            }
            .onFailure { notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
    }

    /** Kartın kullanıcı verdiği adı ya da "Banka •1234". */
    fun cardName(st: CardStatement): String {
        st.liveOf?.let { key -> return tr("${cardNameOf(key)} · güncel", "${cardNameOf(key)} · recent") }
        return cardLabels[st.cardKey()] ?: "${st.bank.displayName} •${st.cardLast4}"
    }

    /** "GARANTI-1234" gibi bir kart anahtarının görünen adı. */
    fun cardNameOf(cardKey: String): String = cardLabels[cardKey] ?: run {
        val bank = erp.core.model.Bank.entries.firstOrNull { it.name == cardKey.substringBefore('-') }
        "${bank?.displayName ?: cardKey.substringBefore('-')} •${cardKey.substringAfter('-')}"
    }

    // ------------------------------------------------ Ekran görüntüsünden eklenen güncel hareketler

    /** Platform ekran görüntüsü seçip okuyabiliyorsa atanır (şimdilik iPhone). */
    var importScreenshots: (() -> Unit)? = null

    /** Kartın henüz ekstreye girmemiş, ekran görüntüsünden eklenmiş hareketleri. */
    fun liveStatement(cardKey: String) = statements.firstOrNull { it.liveOf == cardKey }

    /** Kartın son gerçek ekstresinin kesim tarihi: bu tarihe kadarki hareketler ekstrede sayılır. */
    fun lastCutoff(cardKey: String) = lastStatement(cardKey)?.statementDate

    /** Kartın yüklenmiş son gerçek ekstresi (canlı hareket ve CSV dökümü değil). */
    fun lastStatement(cardKey: String) =
        statements.filter { it.liveOf == null && it.bank != erp.core.model.Bank.OTHER && it.cardKey() == cardKey }.maxByOrNull { it.statementDate }

    /**
     * Kartın güncel hareketlerini [txs] ile değiştirir. Önce yeni içerik yazılır; eski kayıt ancak bundan sonra silinir.
     * Herhangi bir adım başarısız olursa depodaki durum değişmeden kalır ve hata fırlatılır.
     */
    private fun writeLive(cardKey: String, txs: List<StatementTransaction>): CardStatement? {
        val old = liveStatement(cardKey)
        if (txs.isEmpty()) {
            if (old != null) {
                store.delete(old)
                statements.removeAll { it.id() == old.id() }
                statementRevision++
            }
            return null
        }
        val text = erp.core.io.CsvStatementParser.writeLive(cardNameOf(cardKey), cardKey.substringAfter('-'), cardKey, txs)
        // Depo yoksa (önizleme, testler) restore null döner; o durumda hiçbir şey değişmez
        val written = store.restore(text) ?: return null
        if (old != null && old.id() != written.id()) {
            try {
                store.delete(old)
            } catch (e: Throwable) {
                // Eskisi silinemediyse yenisini de geri çek: aynı hareketler iki kez sayılmasın
                bestEffort { store.delete(written) }
                throw e
            }
        }
        if (old != null) statements.removeAll { it.id() == old.id() }
        statements.removeAll { it.id() == written.id() }
        add(written)
        return written
    }

    /** Seçilen hareketleri kartın güncel hareketlerine ekler. */
    fun addLiveTransactions(cardKey: String, txs: List<StatementTransaction>) = addLiveTransactions(mapOf(cardKey to txs))

    /** Birden çok kartın hareketlerini tek seferde ekler; "Geri al" hepsini birden geri çevirir. */
    fun addLiveTransactions(byCard: Map<String, List<StatementTransaction>>) {
        val work = byCard.filterValues { it.isNotEmpty() }
        if (work.isEmpty()) return
        val before = work.keys.associateWith { liveStatement(it)?.transactions.orEmpty() }
        // Hep ya da hiç: bir kart yazılamazsa önceden yazılan kartlar eski hâline döndürülür
        val done = mutableListOf<String>()
        for ((k, txs) in work) {
            val error = runCatching { writeLive(k, before.getValue(k) + txs) }.exceptionOrNull()
            if (error != null) {
                val stuck = done.filter { d -> runCatching { writeLive(d, before.getValue(d)) }.isFailure }
                notify(
                    if (stuck.isEmpty()) tr("Kaydedilemedi, hiçbir hareket eklenmedi: ${error.message}", "Could not save; no transactions were added: ${error.message}")
                    else tr("Kaydedilemedi: ${error.message}. Şu kartlarda eklenenler geri alınamadı: ${stuck.joinToString { cardNameOf(it) }}",
                        "Could not save: ${error.message}. Changes could not be undone for: ${stuck.joinToString { cardNameOf(it) }}")
                )
                return
            }
            done += k
        }
        val total = work.values.sumOf { it.size }
        val where = work.keys.singleOrNull()?.let(::cardNameOf) ?: tr("${work.size} kart", "${work.size} cards")
        notice = Notice(tr("$total hareket eklendi · $where", "$total transactions added · $where"),
            tr("Geri al", "Undo"), { before.forEach { (k, old) -> bestEffort { writeLive(k, old) } }; notify(tr("Geri alındı", "Undone")) })
    }

    /**
     * Kısayollar'dan (Harcama Ekle) gelen tek harcamayı bugünün tarihiyle kartın güncel hareketlerine ekler.
     * [cardKey] Kısayollar'da seçilen kart ("GARANTI-1234"); tanınmazsa son kullanılan, o da yoksa ekstresi en yeni aktif kart.
     */
    fun addQuickExpense(amount: Money, description: String, category: SpendCategory?, cardKey: String? = null) {
        if (amount.isZero || amount.isNegative) { notify(tr("Harcama eklenemedi: tutar geçersiz", "Could not add expense: invalid amount")); return }
        val known = latestAll.map { it.cardKey() }
        val key = cardKey?.takeIf { it in known }
            ?: prefs.get(QUICK_CARD)?.takeIf { it in known }
            ?: latest.maxByOrNull { it.statementDate }?.cardKey()
        val desc = description.trim().ifEmpty { category?.label ?: tr("Harcama", "Expense") }
        if (key == null) {
            // Henüz kart yok (ilk kurulum): Kısayollar'dan gelen harcama boşa gitmesin, nakit harcaması olarak kaydedilir
            update(tr("$desc nakit harcaması olarak eklendi (${amount.fmt()})", "$desc added as cash spending (${amount.fmt()})")) { d ->
                d.copy(cash = d.cash + CashEntry(newId(), today, CashKind.SPEND, amount, desc, category ?: SpendCategory.OTHER))
            }
            return
        }
        saveOrNotify { prefs.set(QUICK_CARD, key) }
        addLiveTransactions(key, listOf(StatementTransaction(today, desc, amount, TxType.PURCHASE, bankCategory = category?.name)))
    }

    /** Kısayollar'daki kart listesi: aktif kartlar, son kullanılan en başta. (anahtar, görünen ad) */
    fun quickExpenseCards(): List<Pair<String, String>> {
        val last = prefs.get(QUICK_CARD)
        return latest.map { it.cardKey() }.distinct().sortedBy { if (it == last) 0 else 1 }.map { it to cardNameOf(it) }
    }

    /**
     * Gerçek ekstre geldiğinde, kesim tarihinden önceki güncel hareketler ekstrede olduğu için düşülür. Kesim gününün
     * kendisindekiler yalnızca ekstrede karşılığı varsa düşülür: o akşamki provizyon sonraki ekstreye kalır
     * (ekran görüntüsü içe aktarmasındaki [erp.core.parse.LiveImport.plan] ile aynı kural).
     */
    private fun reconcileLive(statement: CardStatement) {
        if (statement.bank == erp.core.model.Bank.OTHER || statement.liveOf != null) return
        val live = liveStatement(statement.cardKey()) ?: return
        val cut = statement.statementDate
        val unmatched = statement.transactions.filter { it.date == cut }.toMutableList()
        val keep = live.transactions.filter { t ->
            when {
                t.date > cut -> true
                t.date < cut -> false
                else -> {
                    val j = unmatched.indexOfFirst { erp.core.parse.LiveImport.same(it, t) }
                    if (j >= 0) { unmatched.removeAt(j); false } else true
                }
            }
        }
        if (keep.size != live.transactions.size) bestEffort { writeLive(statement.cardKey(), keep) }
    }

    fun setCardLabel(st: CardStatement, label: String?) {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() && it != "${st.bank.displayName} •${st.cardLast4}" }
        runCatching { store.setCardLabel(st.cardKey(), clean) }
            .onSuccess { cardLabels = if (clean == null) cardLabels - st.cardKey() else cardLabels + (st.cardKey() to clean) }
            .onFailure { notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
    }

    fun deleteStatement(st: CardStatement) {
        val raw = runCatching { store.delete(st) }.getOrElse { notify(tr("Silinemedi: ${it.message}", "Could not delete: ${it.message}")); return }
        statements.removeAll { it.id() == st.id() }
        statementRevision++
        val label = tr("${cardName(st)} · ${st.statementDate.let { "${it.day}.${it.month.ordinal + 1}.${it.year}" }} ekstresi silindi", "${cardName(st)} · ${st.statementDate.let { "${it.day}.${it.month.ordinal + 1}.${it.year}" }} statement deleted")
        notice = if (raw != null) Notice(label, tr("Geri al", "Undo"), {
            runCatching { store.restore(raw) }.getOrNull()?.let { add(it); statementRevision++; notify(tr("Ekstre geri yüklendi", "Statement restored")) }
        }) else Notice(label)
    }

    /** Diskten silinebilenler (ve geri alma için ham metinleri); silinemeyenler bellekte de kalır. */
    private class Removal(val ids: Set<String>, val raws: List<String>, val failed: Int)

    private fun removeStatements(list: List<CardStatement>): Removal {
        val ids = mutableSetOf<String>(); val raws = mutableListOf<String>(); var failed = 0
        list.forEach { st ->
            runCatching { store.delete(st) }
                .onSuccess { raw -> ids += st.id(); raw?.let(raws::add) }
                .onFailure { failed++ }
        }
        statements.removeAll { it.id() in ids }
        return Removal(ids, raws, failed)
    }

    private fun failedSuffix(failed: Int) =
        if (failed == 0) "" else tr(" · $failed ekstre silinemedi", " · $failed statements could not be deleted")

    /**
     * Kartı tümüyle siler: ekstreleri, ona bağlı güncel hareketler (canlı ekstre), adı, durumu, kesim günleri,
     * kayıtlı ödemeleri ve işlem notları. Geride kalsalardı aynı son 4 haneyle yeniden eklenen kartta eski ödeme /
     * notlar "hortlardı". Hesaptan yapılmış ödemelerin tutarı hesaba geri eklenmez (para gerçekten ödendi).
     * "Geri al" hepsini geri getirir.
     */
    fun deleteCard(cardKey: String) {
        val r = removeStatements(statements.filter { it.cardKey() == cardKey || it.liveOf == cardKey })
        val raws = r.raws
        val label = cardLabels[cardKey]; val cardState = cardStates[cardKey]
        if (r.failed == 0) {
            cardFilters = cardFilters - cardKey
            label?.let { runCatching { store.setCardLabel(cardKey, null) }.onSuccess { cardLabels = cardLabels - cardKey } }
            cardState?.let { runCatching { store.setCardState(cardKey, null) }.onSuccess { cardStates = cardStates - cardKey } }
        }
        val prev = data
        val next = if (r.failed > 0) prev else prev.copy(
            txNotes = prev.txNotes.filterKeys { !it.startsWith("$cardKey|") },
            cardPayments = prev.cardPayments.filterNot { it.cardKey == cardKey },
            cardCycles = prev.cardCycles - cardKey,
        )
        val saved = next == prev || runCatching { persist(next) }.onSuccess { data = next }.isSuccess
        statementRevision++
        notice = Notice(tr("${r.ids.size} ekstre silindi", "${r.ids.size} statements deleted") + failedSuffix(r.failed), tr("Geri al", "Undo"), {
            raws.forEach { raw -> runCatching { store.restore(raw) }.getOrNull()?.let(::add) }
            label?.let { runCatching { store.setCardLabel(cardKey, it) }.onSuccess { cardLabels = cardLabels + (cardKey to label) } }
            cardState?.let { runCatching { store.setCardState(cardKey, it) }.onSuccess { cardStates = cardStates + (cardKey to cardState) } }
            if (saved && next != prev) update { cur -> erp.core.budget.Undo.revert(prev, next, cur) }
            statementRevision++
            notify(tr("Ekstreler geri yüklendi", "Statements restored"))
        })
    }

    /**
     * Seçilen veri gruplarını siler. Ekstreler ham metinleriyle, kart ayarları ve kullanıcı verisi
     * önceki hâliyle tutulur; bildirimdeki "Geri al" hepsini geri getirir.
     */
    fun deleteData(parts: Set<DataPart>, statementIds: Set<String> = emptySet()) {
        if (parts.isEmpty() && statementIds.isEmpty()) return
        val all = DataPart.entries.all { it in parts || count(it) == 0 }
        // Geri alma yalnızca bellekte ve birkaç saniye: mümkünse silmeden önce kalıcı bir şifreli yedek de yazılır
        val safety = runCatching { backup?.safetyCopyBeforeDelete() }.getOrNull()
        val removal = removeStatements(statements.filter { st -> st.id() in statementIds || parts.any { it.owns(st) } })
        val raws = removal.raws

        val oldLabels = cardLabels
        val oldStates = cardStates
        if (DataPart.CARDS in parts) {
            oldLabels.keys.forEach { bestEffort { store.setCardLabel(it, null) } }
            oldStates.keys.forEach { bestEffort { store.setCardState(it, null) } }
            cardLabels = emptyMap(); cardStates = emptyMap()
        }

        val prev = data
        val next = DataPart.clear(prev, parts)
        val saved = next == prev || runCatching { persist(next) }.onSuccess { data = next }.isSuccess
        if (statements.isEmpty()) { cardFilters = emptySet(); periodFilters = emptySet() }
        statementRevision++

        val text = when {
            !saved || removal.failed > 0 -> tr("Bazı veriler silinemedi", "Some data could not be deleted") + failedSuffix(removal.failed)
            all -> tr("Tüm veriler silindi", "All data deleted")
            parts.isEmpty() -> tr("${removal.ids.size} ekstre silindi", "${removal.ids.size} statements deleted")
            parts.size == 1 -> tr("${parts.first().title} silindi", "${parts.first().title} deleted")
            else -> tr("${parts.size} veri grubu silindi", "${parts.size} data groups deleted")
        } + (safety?.let { tr(" · silme öncesi yedek: $it", " · backup before deleting: $it") } ?: "")
        notice = Notice(text, tr("Geri al", "Undo"), {
            raws.forEach { raw -> runCatching { store.restore(raw) }.getOrNull()?.let { statements.removeAll { s -> s.id() == it.id() }; statements += it } }
            if (DataPart.CARDS in parts) {
                oldLabels.forEach { (k, v) -> bestEffort { store.setCardLabel(k, v) } }
                oldStates.forEach { (k, v) -> bestEffort { store.setCardState(k, v) } }
                cardLabels = oldLabels + cardLabels; cardStates = oldStates + cardStates
            }
            if (saved && next != prev) update { cur -> erp.core.budget.Undo.revert(prev, next, cur) }
            statementRevision++
            notify(tr("Veriler geri yüklendi", "Data restored"))
        })
    }

    fun reparseStatement(st: CardStatement) {
        runCatching { store.reparse(st) }
            .onSuccess { parsed ->
                if (parsed == null) { notify(tr("Ekstrenin ham metni bulunamadı", "The statement's raw text was not found")); return }
                statements.removeAll { it.id() == st.id() }
                add(parsed)
                // Okuyucu kart / işlem anahtarlarını değiştirdiyse not, ödeme, kesim günü ve kart ayarları yenilerine taşınır
                val change = Rekey.of(st, parsed)
                if (!change.isEmpty) {
                    update { it.rekey(listOf(change)) }
                    cardRenames(listOf(change)).forEach { (from, to) ->
                        cardLabels[from]?.let { v -> if (to !in cardLabels) runCatching { store.setCardLabel(to, v); store.setCardLabel(from, null) }.onSuccess { cardLabels = cardLabels - from + (to to v) } }
                        cardStates[from]?.let { v -> if (to !in cardStates) runCatching { store.setCardState(to, v); store.setCardState(from, null) }.onSuccess { cardStates = cardStates - from + (to to v) } }
                    }
                }
                statementRevision++
                notify(if (parsed == st) tr("Yeniden okundu, değişiklik yok", "Re-read, no changes") else tr("Yeniden okundu ve güncellendi", "Re-read and updated"))
            }
            .onFailure { notify(tr("Okunamadı: ${it.message}", "Could not read: ${it.message}")) }
    }

    /**
     * Bildirim gösterir. Ekranda hâlâ "Geri al" düğmeli bir bildirim varsa onun yerine geçmez, metnine eklenir:
     * ardından gelen sıradan bir bildirim (ör. kur güncellendi) geri alma fırsatını silmesin.
     */
    /**
     * Kalıcı ayar yazımı: başaramazsa kullanıcıya söylenir (değer ekranda değişir ama bir sonraki açılışta eskiye
     * dönerdi; sessizce yutulmasın). Yalnızca son sayfa gibi önemsiz arayüz izleri sessiz kalır.
     */
    private inline fun saveOrNotify(block: () -> Unit): Boolean = persistOrNotify(::notify, block)

    fun notify(text: String) {
        val cur = notice
        notice = if (cur?.action != null) cur.copy(text = "${cur.text} · $text") else Notice(text)
    }

    /** Yedek durumu; kenar çubuğu ve yedek penceresi okur, yedek alınınca yenilenir. */
    var backupStatus by mutableStateOf(runCatching { backup?.status() }.getOrNull())
        private set

    fun refreshBackupStatus() { backupStatus = runCatching { backup?.status() }.getOrNull() }

    /** Geri yüklenen yedekle tüm durumu değiştirir. */
    fun replaceAll(r: BackupService.Restored) {
        statements.clear(); statements.addAll(r.statements)
        data = r.data
        cardLabels = r.labels
        cardStates = r.states
        r.theme?.let { theme = it }
        r.language?.let { setLanguageValue(it) }
        reminders.reloadDisabled()
        cardFilters = emptySet(); periodFilters = emptySet()
        statementRevision++
        refreshBackupStatus()
        onRestored?.invoke()
    }

    /** Yedek geri yüklendikten sonra (iOS: tema / dil Ayarlar uygulamasına yazılır). */
    var onRestored: (() -> Unit)? = null

    /**
     * Açılışta tüm ekstreleri bir kerede ekler: tek tek [add] her ekstrede listeyi tarayıp güncel hareketleri
     * uzlaştırıyordu (yüzlerce ekstrede karesel). Güncel hareketler her kartın en yeni ekstresiyle bir kez uzlaştırılır.
     */
    fun addAll(list: List<CardStatement>) {
        if (list.isEmpty()) return
        val byId = LinkedHashMap<String, CardStatement>()
        statements.forEach { byId[it.id()] = it }
        list.forEach { byId[it.id()] = it }
        statements.clear(); statements.addAll(byId.values)
        statementRevision++
        list.filter { it.bank != erp.core.model.Bank.OTHER && it.liveOf == null }.groupBy { it.cardKey() }.values
            .forEach { reconcileLive(it.maxBy { s -> s.statementDate }) }
    }

    /** Aynı kartın aynı dönemine ait ekstre tekrar yüklenirse eskisinin yerine geçer. */
    fun add(statement: CardStatement) {
        statements.removeAll { it.id() == statement.id() }
        statements += statement
        statementRevision++
        reconcileLive(statement)
    }

    /**
     * Kullanıcı verisini değiştirir ve hemen diske yazar.
     * [undoText] verilirse bildirimde "Geri al" düğmesi çıkar ve önceki hâle döner.
     */
    fun update(undoText: String? = null, change: (UserData) -> UserData) {
        val prev = data
        val next = change(prev)
        if (next == prev) return
        runCatching { persist(next) }
            .onSuccess {
                data = next
                // Geri alma yalnızca bu değişikliğin dokunduğu kayıtları eski hâline döndürür
                if (undoText != null) notice = Notice(undoText, tr("Geri al", "Undo"), { update { cur -> Undo.revert(prev, next, cur) }; notify(tr("Geri alındı", "Undone")) })
            }
            .onFailure { notice = Notice(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
    }

    /** Arayüz dili; değişince tüm arayüz yeniden çizilir. */
    var language by mutableStateOf(Language.fromCode(runCatching { prefs.get("language") }.getOrNull()).also {
        L10n.holder = ObservableLanguage
        L10n.language = it
    })
        private set

    fun setLanguageValue(l: Language) {
        if (l == language) return
        L10n.language = l
        language = l
        saveOrNotify { prefs.set("language", l.code) }
    }

    fun cycleTheme() = setThemeMode(ThemeMode.entries[(theme.ordinal + 1) % ThemeMode.entries.size])

    fun setThemeMode(mode: ThemeMode, announce: Boolean = true) {
        if (mode == theme) return
        theme = mode
        saveOrNotify { saveTheme(theme) }
        if (announce) notify(tr("Tema: ${theme.label}", "Theme: ${theme.label}"))
    }

    /** Dövizli tutarın TL karşılığı; kur girilmemişse null. */
    fun toTry(amount: Money, currency: Currency): Money? =
        if (currency == Currency.TRY) amount else data.fxRates[currency]?.let { amount.timesRatio(it) }

    // ---- Sık kullanılan değişiklikler (hem sayfalardan hem komut paletinden çağrılır) ----

    fun saveSubscription(s: Subscription, undoText: String? = null) =
        update(undoText) { d -> d.copy(subscriptions = d.subscriptions.map { if (it.id == s.id) s else it }.let { l -> if (l.any { it.id == s.id }) l else l + s }) }

    fun deleteSubscription(s: Subscription) =
        update(tr("${s.name} silindi", "${s.name} deleted")) { d -> d.copy(subscriptions = d.subscriptions.filterNot { it.id == s.id }) }

    fun toggleSubscription(s: Subscription) =
        update(if (s.active) tr("${s.name} duraklatıldı", "${s.name} paused") else tr("${s.name} yeniden aktif", "${s.name} active again")) { d ->
            d.copy(subscriptions = d.subscriptions.map { if (it.id == s.id) it.copy(active = !it.active) else it })
        }

    fun saveBill(b: Bill, undoText: String? = null) =
        update(undoText) { d -> d.copy(bills = d.bills.map { if (it.id == b.id) b else it }.let { l -> if (l.any { it.id == b.id }) l else l + b }) }

    fun deleteBill(b: Bill) = update(tr("${b.title} silindi", "${b.title} deleted")) { d -> d.copy(bills = d.bills.filterNot { it.id == b.id }) }

    fun markBillPaid(b: Bill) = saveBill(b.copy(paidBy = ME, paidDate = today), tr("${b.title} ödendi olarak işaretlendi", "${b.title} marked as paid"))

    fun addPerson(name: String) = update(tr("$name eklendi", "$name added")) { it.copy(people = it.people + Person(newId(), name.trim())) }

    /** Kişi yalnızca hiçbir faturada ve ödemede geçmiyorsa silinir (hesap geçmişi bozulmasın). */
    fun deletePerson(id: String): Boolean {
        val d = data
        val used = d.bills.any { b -> b.paidBy == id || b.participants.any { it.personId == id } } ||
            d.settlements.any { it.from == id || it.to == id }
        if (used) return false
        val name = d.people.firstOrNull { it.id == id }?.name ?: return false
        update(tr("$name silindi", "$name deleted")) { it.copy(people = it.people.filterNot { p -> p.id == id }) }
        return true
    }

    fun renamePerson(id: String, name: String) = update { d -> d.copy(people = d.people.map { if (it.id == id) it.copy(name = name) else it }) }

    fun settle(personId: String, theyPaid: Boolean, amount: Money, date: LocalDate = today) {
        val s = if (theyPaid) Settlement(newId(), personId, ME, amount, date) else Settlement(newId(), ME, personId, amount, date)
        update(tr("${data.personName(personId)} ile ${amount.fmt()} ödeme kaydedildi", "${amount.fmt()} payment with ${data.personName(personId)} recorded")) { it.copy(settlements = it.settlements + s) }
    }

    // ---- Kategoriler, işyeri adları ve notlar ----

    fun categoryOf(t: StatementTransaction): SpendCategory = Categorizer.categorize(t, data.categoryRules)

    /** İşyerinin okunur adı; kullanıcı yeniden adlandırdıysa o ad. */
    fun merchantName(description: String): String =
        data.merchantAliases[Categorizer.merchantKey(description)] ?: erp.core.analysis.MerchantNormalizer.normalize(description)

    /** Kategoriyi değiştirir ve aynı işyerinin tüm işlemlerine (sonrakiler dahil) uygular. */
    fun setCategory(t: StatementTransaction, c: SpendCategory) {
        val key = Categorizer.merchantKey(t.description)
        val guess = Categorizer.guess(t.description, t.bankCategory)
        update(tr("${merchantName(t.description)} → ${c.label} (aynı işyerinin tüm işlemleri)", "${merchantName(t.description)} → ${c.label} (all transactions from this merchant)")) { d ->
            d.copy(categoryRules = if (c == guess) d.categoryRules - key else d.categoryRules + (key to c))
        }
    }

    fun setMerchantAlias(description: String, name: String?) {
        val key = Categorizer.merchantKey(description)
        val clean = name?.trim()?.takeIf { it.isNotEmpty() && it != erp.core.analysis.MerchantNormalizer.normalize(description) }
        update(tr("İşyeri adı güncellendi", "Merchant name updated")) { d -> d.copy(merchantAliases = if (clean == null) d.merchantAliases - key else d.merchantAliases + (key to clean)) }
    }

    fun noteOf(card: String, t: StatementTransaction): TxNote? = data.txNotes[txKey(card, t)]

    fun setNote(card: String, t: StatementTransaction, note: TxNote) {
        val key = txKey(card, t)
        update { d -> d.copy(txNotes = if (note.isEmpty) d.txNotes - key else d.txNotes + (key to note)) }
    }

    /** Tüm notlarda kullanılan etiketler, sıklığa göre. */
    val allTags: List<String> get() = data.txNotes.values.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    // ---- Gelir ve bütçe ----

    fun saveIncome(i: Income, undoText: String? = null) =
        update(undoText) { d -> d.copy(incomes = d.incomes.map { if (it.id == i.id) i else it }.let { l -> if (l.any { it.id == i.id }) l else l + i }) }

    fun deleteIncome(i: Income) = update(tr("${i.name} silindi", "${i.name} deleted")) { d -> d.copy(incomes = d.incomes.filterNot { it.id == i.id }) }

    fun setBudget(c: SpendCategory, amount: Money?) =
        update(if (amount == null || amount.minor <= 0) tr("${c.label} limiti kaldırıldı", "${c.label} limit removed") else null) { d ->
            // Sıfır ya da eksi limit anlamsız: limit kaldırılır
            d.copy(budgets = if (amount == null || amount.minor <= 0) d.budgets - c else d.budgets + (c to amount))
        }

    fun monthPlan(on: LocalDate = today) =
        BudgetPlanner.plan(on, data, statements.toList(), latest, now = today) { m, c -> toTry(m, c) }

    // ---- Tarihler: kart kesim günleri, abonelik ve fatura tahsil tarihleri ----

    /** Kullanıcının girdiği kesim / son ödeme günleri; yoksa null (ekstreye göre). */
    fun cardCycle(cardKey: String): CardCycle? = data.cardCycles[cardKey]

    /** Kartın gerçek ekstreleri (CSV dökümleri ve güncel hareketler hariç). */
    fun cardHistory(cardKey: String): List<CardStatement> =
        statements.filter { it.liveOf == null && it.bank != erp.core.model.Bank.OTHER && it.cardKey() == cardKey }

    /** Ekstrelerden çıkarılan döngü: son ekstre, önceki dönemlerle karşılaştırılarak kırpma ve kaydırmalardan arındırılır. */
    fun derivedCycle(st: CardStatement): CardCycle = CardSchedule.derive(cardHistory(st.cardKey()).ifEmpty { listOf(st) })

    /** Kartın etkin döngüsü: elle girilen ya da ekstrelerden çıkarılan. */
    fun effectiveCycle(st: CardStatement): CardCycle = cardCycle(st.cardKey()) ?: derivedCycle(st)

    fun setCardCycle(st: CardStatement, cycle: CardCycle?) {
        val key = st.cardKey()
        update(if (cycle == null) tr("${cardName(st)}: tarihler ekstreye göre", "${cardName(st)}: dates follow the statement") else tr("${cardName(st)}: kesim ayın ${erp.core.text.TrText.possessive(cycle.cutDay)}, son ödeme ${erp.core.text.TrText.possessive(cycle.dueDay)}", "${cardName(st)}: cut-off on the ${erp.core.text.ordinal(cycle.cutDay)}, due on the ${erp.core.text.ordinal(cycle.dueDay)}")) { d ->
            d.copy(cardCycles = if (cycle == null) d.cardCycles - key else d.cardCycles + (key to cycle))
        }
    }

    /** Kartın bugünden sonraki ilk son ödeme tarihi. */
    fun nextDue(st: CardStatement): LocalDate = CardSchedule.nextDue(st, cardCycle(st.cardKey()), today, cardHistory(st.cardKey()))

    fun moveSubscription(s: Subscription, occurrence: LocalDate, to: LocalDate) =
        saveSubscription(s.moveOccurrence(occurrence, to), tr("${s.name}: tahsil ${to.let { "${it.day}.${it.month.ordinal + 1}.${it.year}" }} oldu, sonrakiler de kaydı", "${s.name}: charge moved to ${to.let { "${it.day}.${it.month.ordinal + 1}.${it.year}" }}, later ones shifted too"))

    fun moveBillDue(b: Bill, to: LocalDate) =
        saveBill(b.copy(dueDate = to), tr("${b.title}: son ödeme ${to.day}.${to.month.ordinal + 1}.${to.year}", "${b.title}: due ${to.day}.${to.month.ordinal + 1}.${to.year}"))

    fun moveTrialEnd(s: Subscription, to: LocalDate) = saveSubscription(s.copy(trialEnd = to), tr("${s.name}: deneme bitişi değişti", "${s.name}: trial end changed"))

    // ---- Satın alma hedefleri ----

    fun saveGoal(g: PurchaseGoal, undoText: String? = null) =
        update(undoText) { d -> d.copy(goals = d.goals.map { if (it.id == g.id) g else it }.let { l -> if (l.any { it.id == g.id }) l else l + g }) }

    fun deleteGoal(g: PurchaseGoal) = update(tr("${g.name} silindi", "${g.name} deleted")) { d ->
        d.copy(goals = d.goals.filterNot { it.id == g.id }, sales = d.sales.map { if (it.goalId == g.id) it.copy(goalId = null) else it })
    }

    fun depositToGoal(g: PurchaseGoal, amount: Money) {
        if (amount.isZero) return
        if (amount.isNegative && amount.abs() > g.saved) {
            notify(tr("${g.name}: en fazla ${g.saved.fmt()} geri alınabilir", "${g.name}: at most ${g.saved.fmt()} can be taken back"))
            return
        }
        val next = g.copy(deposits = g.deposits + GoalDeposit(today, amount))
        val done = next.saved >= next.price && g.saved < g.price
        saveGoal(next, if (amount.isNegative) tr("${g.name}: ${amount.abs().fmt()} geri alındı", "${g.name}: ${amount.abs().fmt()} taken back") else
            tr("${g.name}: ${amount.fmt()} ayrıldı", "${g.name}: ${amount.fmt()} set aside") + if (done) tr(" — hedef tutara ulaşıldı", " — target reached") else "")
    }

    fun markGoalBought(g: PurchaseGoal, paid: Money = g.price) =
        saveGoal(g.copy(status = GoalStatus.BOUGHT, doneDate = today, paidAmount = paid), tr("${g.name} alındı olarak işaretlendi", "${g.name} marked as bought"))

    fun dropGoal(g: PurchaseGoal) = saveGoal(g.copy(status = GoalStatus.DROPPED, doneDate = today), tr("${g.name}: vazgeçildi", "${g.name}: dropped"))

    fun reopenGoal(g: PurchaseGoal) = saveGoal(g.copy(status = GoalStatus.PLANNED, doneDate = null, paidAmount = null), tr("${g.name} yeniden planda", "${g.name} back in the plan"))

    // ---- Kart ödemeleri (ekstre sonrası) ----

    fun paymentStatus(st: CardStatement) = st.paymentStatus(data.cardPayments)

    /** Kart ödemesi; [accountId] verilirse tutar o hesabın bakiyesinden düşülür. */
    fun addCardPayment(st: CardStatement, amount: Money, accountId: String? = null) {
        // TL ödeme yalnızca TL hesabından düşülür; döviz / altın hesabına kur çevrimsiz yazılmasın
        val from = accountId?.let { id -> data.accounts.firstOrNull { it.id == id && it.currency == Currency.TRY } }
        val p = CardPayment(newId(), st.cardKey(), st.statementDate, amount, today, from?.id)
        update(tr("${cardName(st)}: ${amount.fmt()} ödeme kaydedildi", "${cardName(st)}: ${amount.fmt()} payment recorded") +
            (from?.let { tr(" · ${it.name} hesabından", " · from ${it.name}") } ?: "")) { d ->
            d.copy(cardPayments = d.cardPayments + p, accounts = d.accounts.adjust(from?.id, -amount, today))
        }
    }

    /** Ekstrenin kayıtlı ödemelerini siler; hesaptan yapılmışlarsa tutar hesaba geri eklenir. */
    fun clearCardPayments(st: CardStatement) =
        update(tr("${cardName(st)} ödemeleri silindi", "${cardName(st)} payments deleted")) { d ->
            val gone = d.cardPayments.filter { it.cardKey == st.cardKey() && it.statementDate == st.statementDate }
            var accounts = d.accounts
            gone.forEach { accounts = accounts.adjust(it.accountId, it.amount, today) }
            d.copy(cardPayments = d.cardPayments - gone.toSet(), accounts = accounts)
        }

    // ---- Varlıklar ----

    var assetsPage by mutableStateOf(AssetsPage.ACCOUNTS)

    /**
     * Hesaplar, yatırımlar, nakit ve satılacaklar; kart borcu aktif kartların son ekstrelerinden, kayıtlı ödemeler
     * düşülerek (hesaptan ödenen borç hem hesaptan hem borçtan düşülüp net varlığı iki kez azaltmasın).
     * Alacak bakiyeli (eksi borçlu) ekstre olduğu gibi sayılır. Kesimden sonra eklenen güncel hareketler (henüz
     * ekstreye girmemiş harcamalar) da borca katılır; ödemeler kart ödemesi olarak ayrıca kaydedildiği için katılmaz.
     */
    fun netWorth(): NetWorth {
        val statementDebt = latest.map { if (it.totalDebt.isNegative) it.totalDebt else paymentStatus(it).remaining }.sum()
        val liveDebt = latest.map { it.cardKey() }.distinct().flatMap { key ->
            liveStatement(key)?.transactions.orEmpty().filter { it.type != erp.core.model.TxType.PAYMENT }
        }.map { it.amount }.sum()
        val cardDebt = statementDebt + liveDebt
        return AssetPlanner.netWorth(data, cardDebt) { m, c -> toTry(m, c) }
    }

    val hasAssets get() = data.accounts.isNotEmpty() || data.holdings.isNotEmpty() || data.cash.isNotEmpty() || data.sales.isNotEmpty()

    /** Bu ayın net varlık kaydını günceller (geri alınabilir bir değişiklik sayılmaz). */
    fun recordNetWorth() {
        if (!hasAssets) return
        val next = AssetPlanner.record(data.netWorthHistory, today, netWorth())
        if (next != data.netWorthHistory) update { it.copy(netWorthHistory = next) }
    }

    fun saveAccount(a: BankAccount, isNew: Boolean) = update(
        if (isNew) tr("${a.name} eklendi", "${a.name} added") else tr("${a.name} güncellendi", "${a.name} updated"),
    ) { d -> d.copy(accounts = d.accounts.upsert(a) { it.id }) }

    fun deleteAccount(a: BankAccount) = update(tr("${a.name} silindi", "${a.name} deleted")) { d ->
        d.copy(
            accounts = d.accounts.filterNot { it.id == a.id },
            holdings = d.holdings.map { if (it.accountId == a.id) it.copy(accountId = null) else it },
            cardPayments = d.cardPayments.map { if (it.accountId == a.id) it.copy(accountId = null) else it },
        )
    }

    /** Bakiyeleri toplu günceller; yalnızca değişenlerin güncelleme tarihi bugün olur. */
    fun setBalances(balances: Map<String, Money>) = update(tr("Bakiyeler güncellendi", "Balances updated")) { d ->
        d.copy(accounts = d.accounts.map { a -> balances[a.id]?.let { b -> a.copy(balance = b, updatedAt = today) } ?: a })
    }

    fun saveHolding(h: Holding, isNew: Boolean) = update(
        if (isNew) tr("${h.name} eklendi", "${h.name} added") else tr("${h.name} güncellendi", "${h.name} updated"),
    ) { d -> d.copy(holdings = d.holdings.upsert(h) { it.id }) }

    fun deleteHolding(h: Holding) = update(tr("${h.name} silindi", "${h.name} deleted")) { d -> d.copy(holdings = d.holdings.filterNot { it.id == h.id }) }

    fun addCash(e: CashEntry) = update(
        when (e.kind) {
            CashKind.SPEND -> tr("Nakit harcama: ${e.amount.fmt()}", "Cash spending: ${e.amount.fmt()}")
            CashKind.IN -> tr("Cüzdana eklendi: ${e.amount.fmt()}", "Added to wallet: ${e.amount.fmt()}")
            CashKind.ADJUST -> tr("Cüzdan sayımla düzeltildi", "Wallet corrected to the count")
        },
    ) { d -> d.copy(cash = d.cash + e) }

    fun deleteCash(e: CashEntry) = update(tr("Hareket silindi", "Entry deleted")) { d -> d.copy(cash = d.cash.filterNot { it.id == e.id }) }

    /** Cüzdanda sayılan tutara göre fark kaydı ekler. */
    fun countCash(counted: Money) {
        val diff = counted - AssetPlanner.cashBalance(data)
        if (diff.isZero) { notify(tr("Cüzdan zaten doğru", "Wallet already matches")); return }
        addCash(CashEntry(newId(), today, CashKind.ADJUST, diff, tr("Sayım farkı", "Count difference")))
    }

    fun saveSale(item: SaleItem, isNew: Boolean) = update(
        if (isNew) tr("${item.name} satılacaklara eklendi", "${item.name} added to items for sale") else tr("${item.name} güncellendi", "${item.name} updated"),
    ) { d -> d.copy(sales = d.sales.upsert(item) { it.id }) }

    fun deleteSale(item: SaleItem) = update(tr("${item.name} silindi", "${item.name} deleted")) { d -> d.copy(sales = d.sales.filterNot { it.id == item.id }) }

    /**
     * Eşya satıldı: fiyat [accountId] hesabına ya da ([toCash]) cüzdana eklenir.
     * Bir hedefe bağlıysa tutar hedefin birikimine eklenir.
     */
    fun sell(item: SaleItem, price: Money, accountId: String?, toCash: Boolean) = update(
        tr("${item.name} ${price.fmt()} karşılığında satıldı", "${item.name} sold for ${price.fmt()}"),
    ) { d ->
        // Çift tetiklenirse (iki kez dokunma, eski diyalog) tutar hesaba / hedefe ikinci kez eklenmesin
        if (d.sales.any { it.id == item.id && it.status == SaleStatus.SOLD }) return@update d
        val sold = item.copy(status = SaleStatus.SOLD, soldAt = today, soldPrice = price)
        d.copy(
            sales = d.sales.upsert(sold) { it.id },
            accounts = d.accounts.adjust(accountId, price, today),
            cash = if (toCash) d.cash + CashEntry(newId(), today, CashKind.IN, price, tr("Satış: ${item.name}", "Sale: ${item.name}")) else d.cash,
            goals = d.goals.map { g -> if (g.id == item.goalId) g.copy(deposits = g.deposits + GoalDeposit(today, price)) else g },
        )
    }

    // ---- Alışveriş listesi ----

    /** "Süt 2 litre 45" gibi satırı çözer: sondaki sayı tahmini fiyat, kalanı ad ve miktar. */
    fun addShopping(text: String) {
        val (name, qty, price) = parseShopping(text) ?: return
        val item = ShoppingItem(newId(), name, qty, price)
        val key = name.lowercase()
        update { d -> d.copy(shopping = d.shopping + item, shoppingHistory = d.shoppingHistory + (key to ((d.shoppingHistory[key] ?: 0) + 1))) }
    }

    fun toggleShopping(item: ShoppingItem) = update { d -> d.copy(shopping = d.shopping.map { if (it.id == item.id) it.copy(done = !it.done) else it }) }

    fun saveShopping(item: ShoppingItem) = update { d -> d.copy(shopping = d.shopping.upsert(item) { it.id }) }

    fun removeShopping(item: ShoppingItem) = update(tr("${item.name} listeden çıkarıldı", "${item.name} removed")) { d -> d.copy(shopping = d.shopping.filterNot { it.id == item.id }) }

    /** Sık alınanlardan çıkarır (ör. yanlış yazılmış bir ad). */
    fun forgetShopping(name: String) = update { d -> d.copy(shoppingHistory = d.shoppingHistory - name.lowercase()) }

    /**
     * Alışveriş bitti: alınanlar listeden kalkar; [spent] verilirse nakit harcaması (Market) olarak kaydedilir.
     */
    fun finishShopping(spent: Money?) = update(
        if (spent != null) tr("Alışveriş tamamlandı · ${spent.fmt()} nakit harcama", "Shopping done · ${spent.fmt()} cash spending")
        else tr("Alınanlar listeden kaldırıldı", "Bought items removed"),
    ) { d ->
        d.copy(
            shopping = d.shopping.filterNot { it.done },
            cash = if (spent != null && !spent.isZero) d.cash + CashEntry(newId(), today, CashKind.SPEND, spent, tr("Market alışverişi", "Grocery shopping"), SpendCategory.MARKET) else d.cash,
        )
    }

    // ---- Kilit (LockController) ----

    val lockController = LockController(prefs, lock, ::notify)
    val lockEnabled get() = lockController.enabled
    /** Kilitliyken içerik çizilmez, yalnızca kilit ekranı görünür. */
    var locked: Boolean
        get() = lockController.locked
        set(v) { lockController.locked = v }
    internal var wallClock: () -> kotlin.time.Instant
        get() = lockController.wallClock
        set(v) { lockController.wallClock = v }
    fun touch() = lockController.touch()
    fun lockIfIdle(minutes: Int = 10) = lockController.lockIfIdle(minutes)
    fun setLockEnabledValue(on: Boolean) = lockController.setLockEnabled(on)

    // ---- Hatırlatmalar ve bildirim merkezi (ReminderService) ----

    val reminders = ReminderService(this, prefs)
    fun pendingReminders() = reminders.pending()
    fun upcomingReminders(days: Int = 45, limit: Int = 60) = reminders.upcoming(days, limit)
    val seenNotifications get() = reminders.seen
    val dismissedNotifications get() = reminders.dismissed
    val disabledNotifications get() = reminders.disabled
    val remindersEnabled get() = reminders.enabled
    fun isNotificationRead(id: String) = reminders.isRead(id)
    fun isNotificationDismissed(id: String) = reminders.isDismissed(id)
    fun markNotificationsSeen(ids: Collection<String>) = reminders.markSeen(ids)
    fun markNotificationsUnread(ids: Collection<String>) = reminders.markUnread(ids)
    fun dismissNotifications(ids: Collection<String>) = reminders.dismiss(ids)
    fun isNotificationEnabled(t: NotificationType) = reminders.isEnabled(t)
    fun setNotificationEnabled(t: NotificationType, on: Boolean) = reminders.setEnabled(t, on)
    fun setRemindersEnabledValue(on: Boolean) = reminders.setRemindersEnabled(on)

    // ---- Ayarlar ----

    /** Komut paletinde son çalıştırılan eylemler (başlıkları), en yeni önce. */
    var recentActions by mutableStateOf(runCatching { prefs.get("recent_actions")?.split('\n')?.filter { it.isNotBlank() } }.getOrNull() ?: emptyList())
        private set

    fun rememberAction(title: String) {
        recentActions = (listOf(title) + recentActions.filter { it != title }).take(5)
        bestEffort { prefs.set("recent_actions", recentActions.joinToString("\n")) }
    }

    var hideAmounts: Boolean
        get() = erp.app.ui.Privacy.hidden
        set(v) { erp.app.ui.Privacy.hidden = v; saveOrNotify { prefs.set("hide_amounts", if (v) "1" else null) } }

    fun toggleAmounts() {
        hideAmounts = !hideAmounts
        notify(if (hideAmounts) tr("Tutarlar gizlendi", "Amounts hidden") else tr("Tutarlar gösteriliyor", "Amounts shown"))
    }

    /** Platform tarafından atanır: CSV dışa aktarma (dosya adı önerisi, içerik). */
    var saveTextFile: (suggestedName: String, content: String) -> Unit = { _, _ -> }
    /** Platform tarafından atanır: CSV içe aktarma penceresini açar. */
    var importCsv: () -> Unit = {}

    // ---- Döviz kurları (FxService) ----

    val fx = FxService(this)
    fun setFxRate(c: Currency, rate: Double?) = fx.setRate(c, rate)
}

/** Kaydı kimliğine göre değiştirir; yoksa sona ekler. */
internal fun <T> List<T>.upsert(item: T, id: (T) -> String): List<T> =
    if (any { id(it) == id(item) }) map { if (id(it) == id(item)) item else it } else this + item

/**
 * [accountId] hesabının bakiyesine TL tutarı [delta] ekler. Hesap yoksa, id null ise ya da hesap TL değilse
 * (döviz / altın: 1.000 TL'nin 1.000 USD ya da 1.000 gram olarak yazılmaması için) değişmez.
 */
internal fun List<BankAccount>.adjust(accountId: String?, delta: Money, today: LocalDate): List<BankAccount> =
    if (accountId == null) this
    else map { if (it.id == accountId && it.currency == Currency.TRY) it.copy(balance = it.balance + delta, updatedAt = today) else it }

/**
 * Alışveriş hızlı girişi: ad, miktar, fiyat. Sondaki sayı şu durumlarda fiyattır: "TL"/"₺" ile yazılmış, kuruşlu
 * ("45,90"), önünde bir miktar var ("süt 2 lt 45") ya da 20 ve üstü ("deterjan 180"). Tek başına küçük sayı
 * miktardır ("yumurta 10" → 10 adet). Ad boşsa null.
 */
fun parseShopping(text: String): Triple<String, String, Money?>? {
    val t = text.trim().takeIf { it.isNotEmpty() } ?: return null
    val qtyRe = Regex("""\s(\d+([.,]\d+)?\s*(adet|kg|gr|g|lt|litre|l|paket|kutu|şişe)?)$""", RegexOption.IGNORE_CASE)
    val priceMatch = Regex("""\s(\d[\d.,]*)\s*(tl|₺)?$""", RegexOption.IGNORE_CASE).find(t)
    val price = priceMatch?.let { m ->
        val number = m.groupValues[1]
        val before = t.substring(0, m.range.first).trim()
        val marked = m.groupValues[2].isNotEmpty() || Regex("""[.,]\d{1,2}$""").containsMatchIn(number) || qtyRe.containsMatchIn(" $before")
        val bigEnough = number.all(Char::isDigit) && (number.toLongOrNull() ?: 0) >= 20
        if (marked || bigEnough) erp.core.budget.QuickEntry.parseAmount(number) else null
    }
    val rest = if (price != null) t.substring(0, priceMatch.range.first).trim() else t
    val qty = qtyRe.find(" $rest")
    val name = (if (qty != null) " $rest".substring(0, qty.range.first) else rest).trim().replaceFirstChar { it.uppercase() }
    if (name.isEmpty()) return null
    return Triple(name, qty?.groupValues?.get(1)?.trim() ?: "", price)
}

/** Önceden zamanlanan tek bir ödeme hatırlatması: [date] günü sabah gösterilir. */
data class Reminder(val id: String, val date: LocalDate, val text: String)
