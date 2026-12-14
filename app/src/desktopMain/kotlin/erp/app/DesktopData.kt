package erp.app

import erp.core.text.tr
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.time.LocalDateTime
import java.util.Properties
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Veri dosyası şifrelemesi için Java şifreleme araçları (Android'dekiyle aynı). */
object JvmCrypto : CryptoPrimitives {
    private val rng = SecureRandom()

    override fun random(size: Int) = ByteArray(size).also(rng::nextBytes)

    override fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBytes: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password, salt, iterations, keyBytes * 8)).encoded

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(aad) }

    override fun aesGcmSeal(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray =
        gcm(Cipher.ENCRYPT_MODE, key, iv, aad).doFinal(plain)

    override fun aesGcmOpen(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? =
        runCatching { gcm(Cipher.DECRYPT_MODE, key, iv, aad).doFinal(sealed) }.getOrNull()

    override fun gzip(data: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(data) } }.toByteArray()

    override fun gunzip(data: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
}

/**
 * Veri dosyasının anahtarı Anahtar Zinciri'nde (macOS) ya da yalnızca kullanıcının okuyabildiği bir dosyada durur.
 * Eski SQLite veritabanının anahtarı aynen kullanılır: taşınan kullanıcıdan yeni bir Anahtar Zinciri izni istenmez.
 */
class DesktopKeyStore(private val appDir: File) : DataFileCipher.KeyStore {
    override fun load(): DataFileCipher.KeyStore.Result = runCatching { SecretStore.existingDatabaseKey(appDir) }.fold(
        { k -> if (k == null) DataFileCipher.KeyStore.Result.Missing else DataFileCipher.KeyStore.Result.Found(k) },
        { e -> DataFileCipher.KeyStore.Result.Unavailable(e.message ?: e.toString()) },
    )

    override fun create(key: ByteArray) = SecretStore.storeDatabaseKey(appDir, key)
}

/** Sık değişen, gizli olmayan arayüz tercihleri (son sayfa, pencere boyu): her değişimde veri dosyası yazılmasın. */
class PropertiesPrefs(private val file: File) : Prefs {
    private val props = Properties().apply { if (file.exists()) bestEffort { file.inputStream().use { load(it) } } }

    override fun get(key: String): String? = synchronized(props) { props.getProperty(key) }

    override fun set(key: String, value: String?) = synchronized(props) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        bestEffort {
            val out = ByteArrayOutputStream().also { props.store(it, null) }.toByteArray()
            writeAtomically(file, out)
        }
    }
}

/**
 * Mac'teki veriler: telefonlardakiyle aynı şifreli JSON deposu ([PayloadStore]). Ana dosya kullanıcı verisini ve
 * ayarları, `ekstreler/` klasörü her ekstrenin ham metnini tutar. Eski SQLite veritabanı (erp.db) varsa ilk açılışta
 * bir kez taşınır ve kenara alınır.
 */
class DesktopData private constructor(val store: PayloadStore, val uiPrefs: Prefs, val notices: List<String>, val cipher: DataFileCipher, val dir: File) {
    companion object {
        val appDir: File by lazy {
            val home = System.getProperty("user.home")
            val os = System.getProperty("os.name").lowercase()
            when {
                "mac" in os -> File(home, "Library/Application Support/KisiselERP")
                "win" in os -> File(System.getenv("APPDATA") ?: home, "KisiselERP")
                else -> File(home, ".local/share/KisiselERP")
            }
        }

        fun now() = LocalDateTime.now().withNano(0).toString()

        /** Taşınan eski veritabanının yeni adı. */
        const val LEGACY_DB_MOVED = "erp-sqlite-eski.db"

        fun open(dir: File = appDir): DesktopData {
            dir.mkdirs()
            val file = File(dir, "budget-veri.bin")
            val statementsDir = File(dir, "ekstreler")
            val cipher = DataFileCipher(JvmCrypto, DesktopKeyStore(dir))
            val uiPrefs = PropertiesPrefs(File(dir, "arayuz.properties"))
            var mainWasPlain = false
            val store = PayloadStore(
                read = { if (file.exists()) cipher.decode(file.readBytes()).also { mainWasPlain = cipher.wasPlain } else null },
                write = { text -> writeAtomically(file, cipher.encode(text)) },
                now = ::now,
                preserveCorrupt = {
                    val name = "kurtarilan-veri-${now().replace(':', '-')}.bin"
                    runCatching { file.copyTo(File(dir, name)) }.map { name }.getOrNull()
                },
                uiPrefs = uiPrefs,
                blobs = object : PayloadStore.BlobStore {
                    override fun names(): List<String> = statementsDir.list()?.filter { it.endsWith(".bin") }.orEmpty()
                    override fun read(name: String) = cipher.decode(File(statementsDir, name).readBytes())
                    override fun write(name: String, content: String) {
                        statementsDir.mkdirs()
                        writeAtomically(File(statementsDir, name), cipher.encode(content))
                    }
                    override fun delete(name: String) { File(statementsDir, name).let { check(!it.exists() || it.delete()) { "silinemedi" } } }
                },
            )
            if (mainWasPlain) store.rewrite()
            val notices = mutableListOf<String>()
            store.recoveredAs?.let { notices += tr("Veri dosyası okunamadı; kopyası ${dir.absolutePath} içinde $it olarak korundu.", "Could not read the data file; a copy was kept in ${dir.absolutePath} as $it.") }
            store.writeBlocked?.let { notices += it }
            store.unreadableStatements.takeIf { it > 0 }?.let { n ->
                notices += tr("$n ekstre dosyası okunamadı; dosyalara dokunulmadı.", "$n statement files could not be read; they were left untouched.")
            }
            if (!file.exists() && store.writeBlocked == null) migrateFromSqlite(dir, store, uiPrefs, notices)
            return DesktopData(store, uiPrefs, notices, cipher, dir)
        }

        /**
         * Eski sürümün şifreli SQLite veritabanını yeni depoya taşır: ekstreler, kullanıcı verisi, kart adları ve tüm
         * tercihler. Başarılı olursa veritabanı silinmez, [LEGACY_DB_MOVED] adıyla kenara alınır.
         */
        private fun migrateFromSqlite(dir: File, store: PayloadStore, uiPrefs: Prefs, notices: MutableList<String>) {
            val legacy = File(dir, "erp.db")
            if (!legacy.exists()) return
            val db = LocalDatabase.open(dir)
            try {
                val payload = db.repo.exportBackup(now())
                store.replaceWith(payload)
                // Taşınabilir olmayan ayarlar (yedek klasörü, son yedek, pencere boyu, arayüz tercihleri) da gelsin
                db.repo.metaWithPrefix("").forEach { (k, v) ->
                    val key = k.removePrefix("pref:")
                    when {
                        key.startsWith("card_label:") || key.startsWith("card_state:") -> Unit
                        key == "window" || key in PayloadStore.UI_KEYS -> if (uiPrefs.get(key) == null) uiPrefs.set(key, v)
                        k.startsWith("pref:") || key in MIGRATED_META -> if (store.get(key) == null) store.set(key, v)
                    }
                }
            } finally {
                bestEffort { db.close() }
            }
            for (suffix in listOf("", "-wal", "-shm")) {
                val f = File(dir, "erp.db$suffix")
                if (f.exists()) f.renameTo(File(dir, LEGACY_DB_MOVED + suffix))
            }
            notices += tr(
                "Verileriniz yeni veri dosyasına taşındı (${store.statements.size} ekstre). Eski veritabanı $LEGACY_DB_MOVED adıyla duruyor.",
                "Your data was moved to the new data file (${store.statements.size} statements). The old database is kept as $LEGACY_DB_MOVED.",
            )
        }

        private val MIGRATED_META = setOf("theme", "backup_last", "backup_auto", "backup_dir")
    }

    /** Yapay zekâ anahtarı: veri anahtarıyla şifreli ayrı dosya (yedeğe girmez). */
    fun aiService(): AiService {
        val file = File(dir, "yz-anahtari.bin")
        val keys = CipherAiKeyStore(cipher, read = { file.takeIf { it.exists() }?.readBytes() }, write = { b -> if (b == null) file.delete() else writeAtomically(file, b) })
        return AiService(keys) { key -> erp.core.ai.JvmAiTransport(key) }
    }
}
