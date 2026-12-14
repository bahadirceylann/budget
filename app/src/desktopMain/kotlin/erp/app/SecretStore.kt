package erp.app

import erp.core.db.EncryptedDb
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Veri dosyasının (eskiden veritabanının) şifreleme anahtarını saklar.
 * macOS'ta Anahtar Zinciri (Keychain) kullanılır; diğer sistemlerde yalnızca kullanıcının okuyabildiği bir dosya.
 *
 * macOS'ta kayıt, uygulamanın kendi derlediği küçük bir Swift yardımcısıyla ([KeychainHelper]) yazılır: kaydın erişim
 * listesinde yalnızca o yardımcı bulunur. `security` komutuyla yazılan eski kayıtları aynı kullanıcıda çalışan her
 * betik onay penceresi çıkmadan okuyabiliyordu; bunlar ilk açılışta yeni kayda taşınıp silinir. Yardımcı
 * derlenemezse (Xcode komut satırı araçları yok) eski yönteme dönülür.
 */
object SecretStore {
    private const val SERVICE = "KisiselERP"
    private const val ACCOUNT = "veritabani-anahtari"
    private val isMac = "mac" in System.getProperty("os.name").lowercase()

    class MissingKeyException(message: String) : Exception(message)

    /**
     * Anahtarı döner. Yoksa ve [allowCreate] doğruysa yeni bir anahtar üretip saklar.
     * Veritabanı dosyası varken anahtar bulunamazsa yeni anahtar üretilmez: eski veriler okunamaz hale gelir.
     */
    fun databaseKey(appDir: File, allowCreate: Boolean): ByteArray {
        read(appDir)?.let { return it }
        if (!allowCreate) throw MissingKeyException(
            "Veritabanı var ama şifreleme anahtarı bulunamadı" + if (isMac) " (Anahtar Zinciri: $SERVICE)." else "."
        )
        val key = ByteArray(EncryptedDb.KEY_BYTES).also { SecureRandom().nextBytes(it) }
        write(appDir, key)
        return read(appDir) ?: error("Anahtar kaydedildi ama geri okunamadı")
    }

    /** Saklı anahtar; yoksa null. Anahtar Zinciri okunamazsa hata fırlatır. */
    fun existingDatabaseKey(appDir: File): ByteArray? = read(appDir)

    /** Yeni anahtarı saklar ve geri okuyarak doğrular; başaramazsa hata fırlatır. */
    fun storeDatabaseKey(appDir: File, key: ByteArray) {
        write(appDir, key)
        check(read(appDir)?.contentEquals(key) == true) { "Anahtar kaydedildi ama geri okunamadı" }
    }

    private fun read(appDir: File): ByteArray? =
        if (isMac) macRead(appDir, ACCOUNT, ACCOUNT_V2, legacy = { it.trim().hexToBytes() }, fromV2 = { it.takeIf { b -> b.size == EncryptedDb.KEY_BYTES } })
        else keyFile(appDir).takeIf { it.exists() }?.readText()?.trim()?.hexToBytes()

    private fun write(appDir: File, key: ByteArray) {
        val hex = key.toHex()
        if (isMac) {
            val helper = KeychainHelper(appDir).takeIf { it.available() }
            val ok = if (helper != null) helper.set(SERVICE, ACCOUNT_V2, "Budget veritabanı anahtarı", key)
            else keychainAdd(ACCOUNT, "Budget veritabanı anahtarı", hex.encodeToByteArray())
            ok || error("Anahtar Zinciri'ne yazılamadı")
        } else {
            val f = keyFile(appDir)
            f.parentFile.mkdirs()
            f.writeText(hex)
            bestEffort { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
    }

    private fun keyFile(appDir: File) = File(appDir, ".db-key")

    // ---- Otomatik yedek parolası (yalnızca kullanıcı "hatırla" derse saklanır) ----
    private const val BACKUP_ACCOUNT = "yedek-parolasi"

    private const val BACKUP_ACCOUNT_V2 = "yedek-parolasi-v2"

    fun backupPassword(appDir: File): CharArray? =
        if (isMac) runCatching {
            macRead(appDir, BACKUP_ACCOUNT, BACKUP_ACCOUNT_V2, legacy = { decodeStored(it.trimEnd('\n')).encodeToByteArray() }, fromV2 = { it })
        }.getOrNull()?.decodeToString()?.toCharArray()
        else File(appDir, ".backup-pass").takeIf { it.exists() }?.readText()?.toCharArray()

    fun setBackupPassword(appDir: File, password: CharArray?) {
        if (isMac) {
            val helper = KeychainHelper(appDir).takeIf { it.available() }
            if (password == null) {
                run("security", "delete-generic-password", "-s", SERVICE, "-a", BACKUP_ACCOUNT)
                helper?.delete(SERVICE, BACKUP_ACCOUNT_V2)
            } else {
                val bytes = String(password).encodeToByteArray()
                val ok = if (helper != null) helper.set(SERVICE, BACKUP_ACCOUNT_V2, "Budget yedek parolası", bytes)
                else keychainAdd(BACKUP_ACCOUNT, "Budget yedek parolası", (STORED_HEX + bytes.toHex()).encodeToByteArray())
                bytes.fill(0)
                ok || error("Anahtar Zinciri'ne yazılamadı")
            }
        } else {
            val f = File(appDir, ".backup-pass")
            if (password == null) f.delete() else {
                f.writeText(String(password))
                bestEffort { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }
            }
        }
    }

    /**
     * Parola Türkçe karakter içerirse `security -w` onu ham bayt (onaltılık) olarak döner; bu yüzden parola
     * "hex:" önekiyle onaltılık saklanır. Öneksiz eski kayıtlar olduğu gibi okunur.
     */
    private const val STORED_HEX = "hex:"

    private fun decodeStored(v: String): String =
        if (!v.startsWith(STORED_HEX)) v
        else runCatching { v.removePrefix(STORED_HEX).chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString() }.getOrDefault(v)

    /**
     * Kaydı `security -i` ile, komutu standart girdiden vererek yazar: gizli değer süreç argümanlarında
     * (`ps` ile görülebilen) yer almaz. Değer onaltılık (-X) verilir, tırnaklama sorunu olmaz.
     */
    private fun keychainAdd(account: String, label: String, secret: ByteArray): Boolean {
        fun q(s: String) = "\"" + s.replace("\"", "") + "\""
        val p = ProcessBuilder("security", "-i").redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use {
            it.write("add-generic-password -s ${q(SERVICE)} -a ${q(account)} -l ${q(label)} -X ${secret.toHex()} -U\n")
        }
        val out = p.inputStream.bufferedReader().readText()
        // security -i hata olsa da 0 döner: yazılanı geri okuyarak doğrula
        return p.waitFor() == 0 && "error" !in out.lowercase() &&
            run("security", "find-generic-password", "-s", SERVICE, "-a", account, "-w") != null
    }

    private const val ACCOUNT_V2 = "veritabani-anahtari-v2"

    /**
     * Gizli değeri okur: önce yardımcının yazdığı yeni kayıt ([v2]); yoksa `security` ile yazılmış eski kayıt ([v1])
     * okunur, yeni kayda taşınır ve taşıma doğrulanınca eskisi silinir. Yeni kayıt var ama okunamıyorsa (kullanıcı
     * Anahtar Zinciri iznini reddetti) hata fırlatılır; eski kayda sessizce dönülmez.
     */
    private fun macRead(appDir: File, v1: String, v2: String, legacy: (String) -> ByteArray?, fromV2: (ByteArray) -> ByteArray?): ByteArray? {
        val helper = KeychainHelper(appDir).takeIf { it.available() }
            ?: return run("security", "find-generic-password", "-s", SERVICE, "-a", v1, "-w")?.let(legacy)
        when (val r = helper.get(SERVICE, v2)) {
            is KeychainHelper.Result.Found -> return fromV2(r.data) ?: error("Anahtar Zinciri kaydı bozuk ($SERVICE / $v2)")
            is KeychainHelper.Result.Failed -> throw MissingKeyException(
                "Anahtar Zinciri'ndeki kayıt okunamadı (${r.reason}). Budget'ın Anahtar Zinciri erişimine izin verip yeniden açın."
            )
            KeychainHelper.Result.Missing -> Unit
        }
        val old = run("security", "find-generic-password", "-s", SERVICE, "-a", v1, "-w")?.let(legacy) ?: return null
        val moved = helper.set(SERVICE, v2, if (v1 == ACCOUNT) "Budget veritabanı anahtarı" else "Budget yedek parolası", old) &&
            (helper.get(SERVICE, v2) as? KeychainHelper.Result.Found)?.data?.let(fromV2)?.contentEquals(old) == true
        if (moved) run("security", "delete-generic-password", "-s", SERVICE, "-a", v1)
        return old
    }

    private fun run(vararg cmd: String): String? {
        val p = ProcessBuilder(*cmd).redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText()
        return if (p.waitFor() == 0) out else null
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray? =
        if (length != EncryptedDb.KEY_BYTES * 2) null else runCatching { chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
}

/**
 * Anahtar Zinciri'ne Security çerçevesiyle (SecItemAdd / SecItemCopyMatching) erişen küçük Swift yardımcısı. İlk
 * kullanımda derlenir. Kaydı kendisi oluşturduğu için kaydın erişim listesinde yalnızca bu ikili (cdhash'iyle) yer
 * alır; başka bir süreç (`security` komutu dahil) okumak isterse macOS kullanıcıya sorar.
 * Gizli değer argümanlarla değil standart girdi/çıktıyla (onaltılık) taşınır; `ps` ile görünmez.
 */
class KeychainHelper(appDir: File) {
    sealed interface Result {
        class Found(val data: ByteArray) : Result
        data object Missing : Result
        class Failed(val reason: String) : Result
    }

    private val helper = File(appDir, "bin/budget-anahtar")

    fun available(): Boolean = helper.canExecute() || compile()

    fun get(service: String, account: String): Result = runCatching {
        val p = ProcessBuilder(helper.absolutePath, "get", service, account).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        val err = p.errorStream.bufferedReader().readText().trim()
        if (!p.waitFor(180, TimeUnit.SECONDS)) { p.destroy(); return Result.Failed("zaman aşımı") }
        when (p.exitValue()) {
            0 -> out.chunked(2).map { it.toInt(16).toByte() }.toByteArray().let(Result::Found)
            NOT_FOUND -> Result.Missing
            else -> Result.Failed("OSStatus ${err.ifEmpty { p.exitValue().toString() }}")
        }
    }.getOrElse { Result.Failed(it.message ?: it.toString()) }

    fun set(service: String, account: String, label: String, secret: ByteArray): Boolean = runCatching {
        val p = ProcessBuilder(helper.absolutePath, "set", service, account, label).redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { w -> w.write(secret.joinToString("") { "%02x".format(it) }) }
        p.inputStream.transferTo(java.io.OutputStream.nullOutputStream())
        p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    fun delete(service: String, account: String): Boolean = runCatching {
        val p = ProcessBuilder(helper.absolutePath, "delete", service, account).redirectErrorStream(true).start()
        p.inputStream.transferTo(java.io.OutputStream.nullOutputStream())
        p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private fun compile(): Boolean = runCatching {
        val swiftc = File("/usr/bin/swiftc").takeIf { it.canExecute() } ?: return false
        helper.parentFile.mkdirs()
        val src = File(helper.parentFile, "budget-anahtar.swift").apply { writeText(SOURCE) }
        val p = ProcessBuilder(swiftc.absolutePath, "-O", "-o", helper.absolutePath, src.absolutePath).redirectErrorStream(true).start()
        p.inputStream.transferTo(java.io.OutputStream.nullOutputStream())
        p.waitFor(180, TimeUnit.SECONDS) && p.exitValue() == 0 && helper.canExecute()
    }.getOrDefault(false)

    companion object {
        const val NOT_FOUND = 44

        internal val SOURCE = """
            import Foundation
            import Security
            let args = CommandLine.arguments
            guard args.count >= 4 else { exit(64) }
            let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: args[2], kSecAttrAccount as String: args[3]]
            func fail(_ s: OSStatus) -> Never { FileHandle.standardError.write("\(s)\n".data(using: .utf8)!); exit(1) }
            switch args[1] {
            case "get":
                var q = base
                q[kSecReturnData as String] = true
                q[kSecMatchLimit as String] = kSecMatchLimitOne
                var out: CFTypeRef?
                let s = SecItemCopyMatching(q as CFDictionary, &out)
                if s == errSecItemNotFound { exit(44) }
                guard s == errSecSuccess, let d = out as? Data else { fail(s) }
                print(d.map { String(format: "%02x", ${'$'}0) }.joined())
                exit(0)
            case "set":
                let chars = Array(String(decoding: FileHandle.standardInput.readDataToEndOfFile(), as: UTF8.self)
                    .trimmingCharacters(in: .whitespacesAndNewlines).utf8)
                guard chars.count % 2 == 0 else { exit(65) }
                var bytes = [UInt8]()
                var i = 0
                while i < chars.count {
                    guard let b = UInt8(String(decoding: chars[i..<i + 2], as: UTF8.self), radix: 16) else { exit(65) }
                    bytes.append(b); i += 2
                }
                SecItemDelete(base as CFDictionary)
                var q = base
                q[kSecValueData as String] = Data(bytes)
                if args.count > 4 { q[kSecAttrLabel as String] = args[4] }
                let s = SecItemAdd(q as CFDictionary, nil)
                if s != errSecSuccess { fail(s) }
                exit(0)
            case "delete":
                let s = SecItemDelete(base as CFDictionary)
                exit(s == errSecSuccess || s == errSecItemNotFound ? 0 : 1)
            default:
                exit(64)
            }
        """.trimIndent()
    }
}
