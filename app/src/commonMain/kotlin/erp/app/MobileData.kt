package erp.app

import erp.core.backup.BackupPayload
import erp.core.text.tr
import erp.core.budget.UserData
import erp.core.model.CardStatement
import erp.core.budget.Rekey
import erp.core.budget.cardKey
import erp.core.budget.cardRenames
import erp.core.budget.moveKey
import erp.core.budget.rekey
import erp.core.budget.txKey
import erp.core.parse.StatementParsers

/**
 * Telefonda verilerin kalıcı deposu: yedek dosyasıyla aynı yapıdaki ([BackupPayload]) JSON. Ekstreler ham
 * metinleriyle saklanır ve açılışta yeniden ayrıştırılır. Diskteki şifrelemeyi [read]/[write] yapar (iOS'ta
 * [DataFileCipher] + Keychain anahtarı, üstüne Veri Koruması). [blobs] verilirse her ham ekstre kendi dosyasında
 * durur ve ana dosyada yalnızca kullanıcı verisi ile ayarlar kalır: bir kategori değişikliği bütün ekstreleri
 * yeniden şifreleyip yazmaz.
 */
class PayloadStore(
    /** Dosya yoksa null döner; dosya var ama okunamıyorsa (ör. cihaz kilitli, bozuk) hata fırlatmalı. */
    private val read: () -> String?,
    /** Dosyayı atomik yazar (geçici dosya + taşıma); başaramazsa hata fırlatmalı. */
    private val write: (String) -> Unit,
    private val now: () -> String,
    /**
     * Okunamayan veri dosyasını, üzerine hiçbir şey yazılmadan önce kenara kopyalar ve kopyanın adını döner.
     * Verilmezse ya da kopya alınamazsa depo salt okunur kalır: dosyanın üzerine yazılmaz.
     */
    private val preserveCorrupt: (() -> String?)? = null,
    /**
     * Sık değişen arayüz tercihleri ([UI_KEYS]: son sayfa, kenar çubuğu, son eylemler) için hafif depo
     * (iOS'ta NSUserDefaults). Verilirse bu anahtarlar veri dosyasına yazılmaz: yoksa her sayfa geçişinde
     * tüm ekstreler ve kullanıcı verisi yeniden yazılırdı. Yedeğe zaten girmeyen anahtarlardır.
     */
    private val uiPrefs: Prefs? = null,
    /** Ekstre başına dosyalar; verilmezse (eski düzen) ekstreler ana dosyanın içinde durur. */
    private val blobs: BlobStore? = null,
) : StatementStore, Prefs {
    /** Ham ekstre dosyalarının klasörü. Okuma ve yazma şifrelemeyi kendisi yapar; hata fırlatabilir. */
    interface BlobStore {
        fun names(): List<String>
        fun read(name: String): String
        fun write(name: String, content: String)
        fun delete(name: String)
    }

    /** Okunamayan dosyanın korunan kopyasının adı (açılışta kullanıcıya söylenir). */
    var recoveredAs: String? = null
        private set

    /** Kayıt kapalıysa nedeni: veri dosyası okunamadı ve kopyası alınamadı. */
    var writeBlocked: String? = null
        private set

    /** Diskte duran ana dosya (ekstresiz) ve ekstre dosyaları: commit yalnızca bunlardan farklı olanı yazar. */
    private var diskMain: BackupPayload? = null
    private val diskBlobs = LinkedHashMap<String, BackupPayload.RawStatement>()

    /** Okunamayan ekstre dosyası sayısı (dosyalara dokunulmaz, kullanıcıya söylenir). */
    var unreadableStatements = 0
        private set

    private var payload: BackupPayload = load().also { diskMain = it }.let(::withBlobs)

    /** Ekstre dosyalarını okuyup ana dosyadakilerle birleştirir (eski sürümün ana dosyadaki ekstreleri ilk kayıtta taşınır). */
    private fun withBlobs(main: BackupPayload): BackupPayload {
        val b = blobs ?: return main
        val names = try { b.names() } catch (e: Throwable) {
            writeBlocked = writeBlocked ?: (e.message ?: e.toString())
            return main
        }
        names.forEach { n ->
            try { diskBlobs[n] = BackupPayload.decodeStatement(b.read(n)) }
            catch (e: StoreUnavailableException) { writeBlocked = writeBlocked ?: e.message }
            catch (e: Throwable) { unreadableStatements++ }
        }
        val fromMain = main.statements.filter { blobName(it) !in diskBlobs }
        return main.copy(statements = fromMain + diskBlobs.values)
    }

    private fun empty() = BackupPayload(createdAt = now(), statements = emptyList(), userData = UserData())

    private fun load(): BackupPayload {
        val raw = try { read() } catch (e: StoreUnavailableException) {
            // Geçici erişim sorunu: dosya bozuk değil, kenara alınmaz; bu oturumda üzerine de yazılmaz
            writeBlocked = e.message
            return empty()
        } catch (e: Throwable) { return corrupt() } ?: return empty()
        return runCatching { BackupPayload.decode(raw) }.getOrElse { e ->
            if (e !is erp.core.backup.NewerFormatException) return corrupt()
            // Daha yeni sürümün dosyası bozuk değil: veriler gösterilir ama üzerine yazılmaz
            writeBlocked = e.message
            runCatching { BackupPayload.decodeReadOnly(raw) }.getOrElse { empty() }
        }
    }

    private fun corrupt(): BackupPayload {
        val kept = preserveCorrupt?.let { p -> runCatching { p() }.getOrNull() }
        if (kept != null) recoveredAs = kept
        else writeBlocked = tr(
            "Veri dosyası okunamadı ve kopyası alınamadı. Verileriniz silinmesin diye değişiklikler kaydedilmiyor; uygulamayı kapatıp yeniden açın.",
            "The data file could not be read or copied. To protect your data, changes are not being saved; close and reopen the app.",
        )
        return empty()
    }

    /** Ekstre kimliği → (ayrıştırılmış ekstre, ham kayıt). */
    private val parsed = LinkedHashMap<String, Pair<CardStatement, BackupPayload.RawStatement>>()

    init {
        reparseAll(); migrateKeys()
        // Eski düzenin tek dosyasındaki ekstreler kendi dosyalarına taşınır; ana dosya ancak onlar yazıldıktan sonra küçülür
        if (blobs != null && writeBlocked == null && diskMain?.statements?.isNotEmpty() == true) bestEffort { commit(payload) }
    }

    private fun reparseAll() {
        parsed.clear()
        payload.statements.forEach { r -> runCatching { StatementParsers.parse(r.rawText) }.getOrNull()?.let { parsed[it.id()] = it to r } }
    }

    /**
     * Ekstreler her açılışta yeniden ayrıştırılır. Okuyucu güncellenip bir ekstrenin kart ya da işlem anahtarları
     * değiştiyse kart adı, durumu, kesim günü, ödemeler ve notlar yeni anahtarlara taşınır; anahtarlar kaydedilir.
     */
    private fun migrateKeys() {
        if (writeBlocked != null || parsed.isEmpty()) return
        val changes = mutableListOf<Rekey>()
        val fresh = parsed.mapValues { (_, v) ->
            val (st, r) = v
            val keys = keysOf(st)
            r.parsedAs?.takeIf { it != keys }?.let { old ->
                runCatching { kotlinx.datetime.LocalDate.parse(old.statementDate) }.getOrNull()
                    ?.let { changes += Rekey.of(old.cardKey, it, old.txKeys, st) }
            }
            st to r.copy(parsedAs = keys)
        }
        if (fresh.all { (id, v) -> parsed[id]?.second == v.second }) return
        val renames = cardRenames(changes)
        var settings = payload.settings
        renames.forEach { (from, to) -> listOf(LABEL, STATE).forEach { p -> settings = settings.moveKey(p + from, p + to) } }
        val byOld = parsed.values.associate { it.second to fresh[it.first.id()]!!.second }
        val next = payload.copy(
            statements = payload.statements.map { byOld[it] ?: it },
            userData = payload.userData.rekey(changes),
            settings = settings,
        )
        // Yazılamazsa bir sonraki açılışta yeniden denenir; eski anahtarlar dosyada durduğu için kayıp olmaz
        runCatching { commit(next) }.onSuccess { parsed.putAll(fresh) }
    }

    private fun keysOf(st: CardStatement) = BackupPayload.ParsedKeys.of(st)

    /**
     * Yeni içeriği önce diske yazar; ancak yazım başarılıysa bellekteki hâli değiştirir. Ekstre dosyaları varsa
     * yalnızca değişenler yazılır: önce yeni ekstreler, sonra ana dosya, en son artık kullanılmayan ekstreler silinir
     * (arada kesilirse fazladan dosya kalabilir, veri kaybolmaz).
     */
    private fun commit(next: BackupPayload) {
        writeBlocked?.let { throw IllegalStateException(it) }
        val b = blobs
        if (b == null) {
            write(next.encode())
            payload = next
            return
        }
        val wanted = next.statements.associateBy(::blobName)
        wanted.forEach { (n, r) -> if (diskBlobs[n] != r) { b.write(n, BackupPayload.encodeStatement(r)); diskBlobs[n] = r } }
        val main = next.copy(statements = emptyList())
        if (main != diskMain) { write(main.encode()); diskMain = main }
        (diskBlobs.keys - wanted.keys).forEach { n -> runCatching { b.delete(n) }.onSuccess { diskBlobs.remove(n) } }
        payload = next
    }

    val statements: List<CardStatement> get() = parsed.values.map { it.first }

    /** Hiç ekstre ya da kullanıcı verisi yok (ör. bozuk dosya kurtarıldıktan hemen sonra). */
    val isEmpty: Boolean get() = payload.statements.isEmpty() && payload.userData == UserData()
    val userData: UserData get() = payload.userData

    fun saveUserData(d: UserData) = commit(payload.copy(userData = d))

    /** Okunan içeriği olduğu gibi yeniden yazar (ör. eski düz dosyayı şifreli biçime geçirmek için). */
    fun rewrite(): Boolean = writeBlocked == null && recoveredAs == null && runCatching {
        diskMain = null; diskBlobs.clear()
        commit(payload)
    }.isSuccess

    // ---- Prefs
    override fun get(key: String): String? {
        // Eski sürümün dosyaya yazdığı değer, hafif depoda henüz yoksa okunur
        if (uiPrefs != null && key in UI_KEYS) uiPrefs.get(key)?.let { return it }
        return payload.settings[key]
    }
    override fun set(key: String, value: String?) {
        if (uiPrefs != null && key in UI_KEYS) {
            uiPrefs.set(key, value)
            // Eski sürümden kalan kopya bir kez silinir; sonraki değişiklikler veri dosyasına dokunmaz
            if (key in payload.settings) setInPayload(key, null)
            return
        }
        setInPayload(key, value)
    }

    private fun setInPayload(key: String, value: String?) {
        if (payload.settings[key] == value) return
        val next = payload.copy(settings = if (value == null) payload.settings - key else payload.settings + (key to value))
        // Ayarlar (tema, son sayfa…) kayıt kapalıyken yalnızca bu oturumda geçerli olur; hata göstermeye değmez
        if (writeBlocked != null) payload = next else commit(next)
    }

    // ---- StatementStore
    override fun delete(st: CardStatement): String? {
        val e = parsed[st.id()] ?: return null
        commit(payload.copy(statements = payload.statements - e.second))
        parsed.remove(st.id())
        return e.second.rawText
    }

    override fun restore(raw: String): CardStatement? {
        val st = StatementParsers.parse(raw)
        val old = parsed[st.id()]
        val rec = BackupPayload.RawStatement(raw, now(), keysOf(st))
        commit(payload.copy(statements = payload.statements - listOfNotNull(old?.second).toSet() + rec))
        parsed[st.id()] = st to rec
        return st
    }

    /**
     * Birden çok ekstreyi tek yazımda kaydeder (her biri için tüm veri dosyasını yeniden şifreleyip yazmamak için).
     * Ayrıştırılamayan metinler atlanır; sonuç her metin için sırayla döner.
     */
    fun restoreAll(raws: List<String>): List<Result<CardStatement>> {
        val results = raws.map { raw -> runCatching { StatementParsers.parse(raw) to raw } }
        val ok = results.mapNotNull { it.getOrNull() }.associateBy { it.first.id() }.values
        if (ok.isEmpty()) return results.map { r -> r.map { it.first } }
        val recs = ok.map { (st, raw) -> st to BackupPayload.RawStatement(raw, now(), keysOf(st)) }
        val replaced = recs.mapNotNull { (st, _) -> parsed[st.id()]?.second }.toSet()
        commit(payload.copy(statements = payload.statements - replaced + recs.map { it.second }))
        recs.forEach { (st, rec) -> parsed[st.id()] = st to rec }
        return results.map { r -> r.map { it.first } }
    }

    override fun reparse(st: CardStatement): CardStatement? {
        val e = parsed[st.id()] ?: return null
        val fresh = StatementParsers.parse(e.second.rawText)
        // Kimlik değiştiyse harita da güncellensin: yoksa sonraki silme eski kimliği arar ve boşa düşer
        if (fresh.id() != st.id()) parsed.remove(st.id())
        parsed[fresh.id()] = fresh to e.second
        return fresh
    }

    override fun cardLabels() = withPrefix(LABEL)
    override fun setCardLabel(cardKey: String, label: String?) = set(LABEL + cardKey, label)
    override fun cardStates() = withPrefix(STATE)
    override fun setCardState(cardKey: String, state: String?) = set(STATE + cardKey, state)

    private fun withPrefix(p: String) = payload.settings.filterKeys { it.startsWith(p) }.mapKeys { it.key.removePrefix(p) }

    // ---- Yedek

    /** Yedeğe yazılacak içerik: yalnızca taşınabilir ayarlar (son sayfa, yedek tarihi gibi cihaza özgü olanlar değil). */
    fun export(createdAt: String) = payload.copy(
        createdAt = createdAt,
        settings = payload.settings.filterKeys { k -> BackupPayload.PORTABLE_SETTINGS.any { k.startsWith(it) } },
    )

    /** Her şeyi yedektekilerle değiştirir; cihaza özgü ayarlar korunur. */
    fun replaceWith(b: BackupPayload): BackupService.Restored {
        // Yedekteki ekstrelerin hiçbiri okunamıyorsa (yanlış / bozuk dosya, daha yeni sürüm) mevcut veriler ezilmez
        if (b.statements.isNotEmpty() && b.statements.none { r -> runCatching { StatementParsers.parse(r.rawText) }.isSuccess }) throw IllegalStateException(tr(
            "Yedekteki ${b.statements.size} ekstrenin hiçbiri okunamadığı için geri yükleme yapılmadı; mevcut verilerinize dokunulmadı.",
            "Restore cancelled because none of the ${b.statements.size} statements in the backup could be read; your current data was not touched.",
        ))
        val local = payload.settings.filterKeys { k -> BackupPayload.PORTABLE_SETTINGS.none { k.startsWith(it) } }
        commit(b.copy(settings = local + b.settings))
        reparseAll()
        migrateKeys()
        val failed = b.statements.size - parsed.size
        return BackupService.Restored(
            statements = statements, data = userData, labels = cardLabels(), states = cardStates(),
            summary = tr("${parsed.size} ekstre, ${b.userData.subscriptions.size} abonelik, ${b.userData.bills.size} fatura geri yüklendi", "Restored ${parsed.size} statements, ${b.userData.subscriptions.size} subscriptions, ${b.userData.bills.size} bills") +
                (if (failed > 0) tr(" ($failed ekstre okunamadı)", " ($failed statements could not be read)") else "") + tr(" · yedek tarihi ${b.createdAt.take(10)}", " · backup from ${b.createdAt.take(10)}"),
            theme = get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() },
            language = get("language")?.let(erp.core.text.Language::fromCode),
        )
    }

    companion object {
        private const val LABEL = "card_label:"
        private const val STATE = "card_state:"
        /** [uiPrefs] verildiğinde veri dosyası yerine orada tutulan anahtarlar. */
        val UI_KEYS = setOf("last_screen", "sidebar_collapsed", "recent_actions")

        /** Ekstre dosyasının adı ham metnin özetinden: okuyucu güncellenip kimlik değişse de dosya aynı kalır. */
        fun blobName(r: BackupPayload.RawStatement): String {
            var h = -0x340d631b7bdddcdbL
            r.rawText.forEach { c -> h = (h xor c.code.toLong()) * 0x100000001b3L }
            return h.toULong().toString(16).padStart(16, '0') + ".bin"
        }
    }
}

/** Platformun şifreleme ve sıkıştırma araçları (iOS'ta CommonCrypto + CryptoKit + zlib). */
interface CryptoPrimitives {
    fun random(size: Int): ByteArray
    /** PBKDF2-HMAC-SHA256; parola UTF-8 baytlarıyla (Java'nın PBEKeySpec'i gibi). */
    fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBytes: Int): ByteArray
    /** Şifreli metin + 16 baytlık etiket. */
    fun aesGcmSeal(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray
    /** Etiket tutmazsa (yanlış parola / bozuk dosya) null. */
    fun aesGcmOpen(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray?
    fun gzip(data: ByteArray): ByteArray
    fun gunzip(data: ByteArray): ByteArray
    /**
     * [maxBytes]'tan büyük açılan veride [BackupTooLargeException] fırlatır. Platformlar açarken (parça parça)
     * denetlemeli: bozuk ya da kötü niyetli bir dosya (zip bombası) belleği doldurmadan durulsun. Varsayılan
     * uygulama yalnızca sonradan denetler.
     */
    fun gunzipLimited(data: ByteArray, maxBytes: Long): ByteArray =
        gunzip(data).also { if (it.size > maxBytes) throw BackupTooLargeException() }
}

class BackupTooLargeException : Exception(tr("Yedek dosyası beklenenden çok büyük; bozuk olabilir.", "The backup file is unexpectedly large; it may be damaged."))

class WrongPasswordException : Exception(tr("Parola yanlış ya da yedek dosyası bozuk.", "Wrong password or damaged backup file."))
class NotABackupException : Exception(tr("Bu dosya bir Budget yedeği değil.", "This file is not a Budget backup."))

/**
 * Masaüstündeki `BackupCrypto` ile birebir aynı `.erpyedek` biçimi:
 *   "KERPYDK1" | yineleme (4 bayt, büyük uçlu) | tuz (16) | IV (12) | AES-256-GCM(gzip(JSON)), başlık AAD olarak doğrulanır.
 */
class BackupFormat(private val c: CryptoPrimitives) {
    fun encrypt(payload: BackupPayload, password: CharArray): ByteArray {
        val salt = c.random(SALT)
        val iv = c.random(IV)
        val header = MAGIC + ITERATIONS.toBytes() + salt + iv
        val key = c.pbkdf2(password, salt, ITERATIONS, 32)
        return header + c.aesGcmSeal(key, iv, header, c.gzip(payload.encode().encodeToByteArray()))
    }

    fun decrypt(bytes: ByteArray, password: CharArray): BackupPayload {
        if (bytes.size > MAX_FILE_BYTES) throw BackupTooLargeException()
        if (!isBackup(bytes)) throw NotABackupException()
        var p = MAGIC.size
        val iterations = bytes.copyOfRange(p, p + 4).toInt(); p += 4
        if (iterations !in 10_000..10_000_000) throw NotABackupException()
        val salt = bytes.copyOfRange(p, p + SALT); p += SALT
        val iv = bytes.copyOfRange(p, p + IV); p += IV
        val key = c.pbkdf2(password, salt, iterations, 32)
        val plain = c.aesGcmOpen(key, iv, bytes.copyOfRange(0, p), bytes.copyOfRange(p, bytes.size)) ?: throw WrongPasswordException()
        return BackupPayload.decode(c.gunzipLimited(plain, MAX_JSON_BYTES).decodeToString())
    }

    fun isBackup(bytes: ByteArray) = bytes.size > MAGIC.size + 4 + SALT + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    private fun Int.toBytes() = byteArrayOf((this ushr 24).toByte(), (this ushr 16).toByte(), (this ushr 8).toByte(), toByte())
    private fun ByteArray.toInt() = (this[0].toInt() and 0xff shl 24) or (this[1].toInt() and 0xff shl 16) or (this[2].toInt() and 0xff shl 8) or (this[3].toInt() and 0xff)

    companion object {
        private val MAGIC = "KERPYDK1".encodeToByteArray()
        private const val ITERATIONS = 310_000
        /** Masaüstündeki (BackupCrypto) sınırlarla aynı: şifreli dosya 64 MB, açılmış JSON 256 MB. */
        const val MAX_FILE_BYTES = 64L * 1024 * 1024
        const val MAX_JSON_BYTES = 256L * 1024 * 1024
        private const val SALT = 16
        private const val IV = 12
    }
}

/**
 * Telefondaki yedekleme: yedek, uygulamanın Dosyalar'da görünen klasörüne yazılır;
 * geri yükleme için Dosyalar / iCloud Drive'dan `.erpyedek` seçilir.
 */
class MobileBackup(
    private val store: PayloadStore,
    private val format: BackupFormat,
    private val now: () -> String,
    private val pick: (onPicked: (String) -> Unit) -> Unit,
    private val readFile: (path: String) -> ByteArray,
    /** Dosyayı yazar, kaydedilen yolu döner. */
    private val saveFile: (name: String, bytes: ByteArray) -> String,
    private val folderLabel: String,
    /** Geri yüklenen yedeğin geçici kopyasını siler (dışarıdan alınmışsa). */
    private val discard: (path: String) -> Unit = {},
    /** Yedekleme penceresindeki açıklamalar; null ise iOS'taki (Dosyalar / iCloud Drive) metinler. */
    private val saveHint: (() -> String)? = null,
    private val restoreHint: (() -> String)? = null,
) : BackupService {
    override fun status() = BackupService.Status(store.get(KEY_LAST), false, folderLabel, false, mobile = true,
        saveHint = saveHint?.invoke(), restoreHint = restoreHint?.invoke())

    override suspend fun backupNow(password: CharArray?, remember: Boolean): String? {
        val pw = password ?: error(tr("Yedek parolası gerekli", "Backup password required"))
        // Bozuk dosya kurtarıldıktan sonra uygulama boş açılır: boş yedek, iyi bir yedeğin yerini almasın
        if (store.recoveredAs != null && store.isEmpty) error(tr(
            "Veri dosyası okunamadığı için uygulama boş açıldı; boş yedek alınmadı. Önce eski bir yedeği geri yükleyin.",
            "The app opened empty because the data file could not be read; an empty backup was not taken. Restore an earlier backup first.",
        ))
        val stamp = now()
        val payload = store.export(stamp)
        // Yavaş kısım (PBKDF2 + şifreleme + yazım) arayüzü dondurmasın; veri okuma ve kayıt işaretleme burada kalır
        val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { saveFile(backupFileName(stamp), format.encrypt(payload, pw)) }
        store.set(KEY_LAST, stamp)
        return path
    }

    override fun setAuto(enabled: Boolean) = error(tr("Telefonda otomatik yedek yok", "No automatic backup on the phone"))
    override fun chooseFolder(): String? = null
    override fun forgetPassword() {}
    override fun pickBackupFile(onPicked: (String) -> Unit) = pick(onPicked)
    override fun restore(path: String, password: CharArray): BackupService.Restored {
        val incoming = format.decrypt(readFile(path), password)
        // Geri yüklemeden önce mevcut verilerin güvenlik kopyası (aynı parolayla); alınamazsa hiçbir şey değişmez
        val safety = if (store.isEmpty) null else runCatching {
            val stamp = now()
            saveFile(safetyFileName(stamp), format.encrypt(store.export(stamp), password))
        }.getOrElse { e ->
            throw IllegalStateException(tr(
                "Mevcut verilerin güvenlik kopyası alınamadığı için geri yükleme yapılmadı; verilerinize dokunulmadı. (${e.message})",
                "Restore cancelled because a safety copy of your current data could not be written; nothing was changed. (${e.message})",
            ), e)
        }
        val r = store.replaceWith(incoming)
        bestEffort { discard(path) }
        val name = safety?.substringAfterLast('/')
        return if (name == null) r else r.copy(summary = r.summary + tr(
            " · önceki veriler \"$name\" olarak $folderLabel klasöründe (aynı parolayla)",
            " · previous data saved as \"$name\" in $folderLabel (same password)",
        ))
    }

    companion object {
        const val KEY_LAST = "backup_last"
        /** Saat de adda: aynı gün alınan yedekler birbirinin üzerine yazılmaz. */
        fun safetyFileName(stamp: String) = "Budget geri yükleme öncesi ${stamp.take(19).replace('T', ' ').replace(':', '.')}.erpyedek"
        fun backupFileName(stamp: String) = "Budget yedek ${stamp.take(19).replace('T', ' ').replace(':', '.')}.erpyedek"
    }
}

/** Veri dosyası şu an okunamıyor (ör. anahtar deposuna erişilemedi); dosya bozuk sayılmaz, üzerine yazılmaz. */
class StoreUnavailableException(message: String) : Exception(message)

/** Veri dosyası bu cihazdaki anahtarla açılamıyor (anahtar kaybolmuş ya da dosya bozuk): bozuk dosya gibi korunur. */
class DataKeyMismatchException : Exception(tr("Veri dosyası bu cihazın anahtarıyla açılamadı.", "The data file could not be opened with this device's key."))

/**
 * Telefondaki veri dosyasının şifrelemesi: anahtar platformun anahtar deposunda (iOS'ta Keychain) durur,
 * dosya cihazdan dışarı alınsa da okunamaz.
 *   "BUDGETD1" | IV (12) | AES-256-GCM(UTF-8 JSON), başlık AAD olarak doğrulanır.
 * Eski sürümlerin düz JSON dosyası okunur; [wasPlain] ile bildirilir ve ilk kayıtta şifrelenir.
 */
class DataFileCipher(
    private val c: CryptoPrimitives,
    private val keys: KeyStore,
) {
    /** Anahtar deposu: [Result.Missing] yalnızca anahtar hiç yoksa; erişim hatası [Result.Unavailable]. */
    interface KeyStore {
        sealed interface Result {
            class Found(val key: ByteArray) : Result
            data object Missing : Result
            class Unavailable(val reason: String) : Result
        }
        fun load(): Result
        /** Yeni anahtarı saklar; başaramazsa hata fırlatır. */
        fun create(key: ByteArray)
    }

    /** Son okunan dosya şifresiz (eski biçim) miydi? */
    var wasPlain = false
        private set

    private var cached: ByteArray? = null

    private fun key(create: Boolean): ByteArray? {
        cached?.let { return it }
        return when (val r = keys.load()) {
            is KeyStore.Result.Found -> r.key.also { check(it.size == 32) { "anahtar boyu" }; cached = it }
            is KeyStore.Result.Unavailable -> throw StoreUnavailableException(tr(
                "Veri dosyasının anahtarına şu an erişilemiyor (${r.reason}). Verileriniz silinmesin diye değişiklikler kaydedilmiyor; uygulamayı kapatıp yeniden açın.",
                "The data file's key is not available right now (${r.reason}). To protect your data, changes are not being saved; close and reopen the app.",
            ))
            KeyStore.Result.Missing -> if (!create) null else c.random(32).also { keys.create(it); cached = it }
        }
    }

    fun isSealed(bytes: ByteArray) = bytes.size > MAGIC.size + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** Dosya baytlarını metne çevirir. Anahtar yoksa ya da etiket tutmazsa [DataKeyMismatchException]. */
    fun decode(bytes: ByteArray): String {
        if (!isSealed(bytes)) {
            wasPlain = true
            return bytes.decodeToString(throwOnInvalidSequence = true)
        }
        wasPlain = false
        val k = key(create = false) ?: throw DataKeyMismatchException()
        val header = bytes.copyOfRange(0, MAGIC.size + IV)
        val plain = c.aesGcmOpen(k, header.copyOfRange(MAGIC.size, header.size), header, bytes.copyOfRange(header.size, bytes.size))
            ?: throw DataKeyMismatchException()
        return plain.decodeToString(throwOnInvalidSequence = true)
    }

    fun encode(text: String): ByteArray {
        val k = key(create = true)!!
        val iv = c.random(IV)
        val header = MAGIC + iv
        return header + c.aesGcmSeal(k, iv, header, text.encodeToByteArray())
    }

    companion object {
        private val MAGIC = "BUDGETD1".encodeToByteArray()
        private const val IV = 12
    }
}
