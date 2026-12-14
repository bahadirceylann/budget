package erp.core.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Yedek dosyası biçimi:
 *   "KERPYDK1" (8 bayt) | yineleme sayısı (4 bayt) | tuz (16 bayt) | IV (12 bayt) | AES-256-GCM şifreli, gzip'li JSON
 * Anahtar parolanın PBKDF2-HMAC-SHA256 ile türetilmesiyle elde edilir. GCM bütünlüğü de doğrular:
 * yanlış parola ya da bozulmuş dosya açılmaz.
 */
object BackupCrypto {
    private val MAGIC = "KERPYDK1".toByteArray()
    private const val ITERATIONS = 310_000
    private const val SALT = 16
    private const val IV = 12

    class WrongPasswordException : Exception("Parola yanlış ya da yedek dosyası bozuk.")
    class NotABackupException : Exception("Bu dosya bir Budget yedeği değil.")
    class TooLargeException : Exception("Yedek dosyası beklenenden çok büyük; bozuk olabilir.")

    /** Yedek dosyasının ve açılmış verinin üst sınırı (bozuk / kötü niyetli dosya belleği doldurmasın). */
    const val MAX_FILE_BYTES = 64L * 1024 * 1024
    const val MAX_JSON_BYTES = 256L * 1024 * 1024

    fun encrypt(payload: BackupPayload, password: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(SALT).also(rnd::nextBytes)
        val iv = ByteArray(IV).also(rnd::nextBytes)
        val plain = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(payload.encode().toByteArray()) } }.toByteArray()
        val header = MAGIC + ITERATIONS.toBytes() + salt + iv
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
            updateAAD(header)
        }
        return header + cipher.doFinal(plain)
    }

    fun decrypt(bytes: ByteArray, password: CharArray): BackupPayload {
        if (!isBackup(bytes)) throw NotABackupException()
        var p = MAGIC.size
        val iterations = bytes.copyOfRange(p, p + 4).toInt(); p += 4
        if (iterations !in 10_000..10_000_000) throw NotABackupException()
        val salt = bytes.copyOfRange(p, p + SALT); p += SALT
        val iv = bytes.copyOfRange(p, p + IV); p += IV
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
            updateAAD(bytes.copyOfRange(0, p))
        }
        val plain = try { cipher.doFinal(bytes, p, bytes.size - p) } catch (e: AEADBadTagException) { throw WrongPasswordException() }
        val json = GZIPInputStream(ByteArrayInputStream(plain)).use { gz ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = gz.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_JSON_BYTES) throw TooLargeException()
            }
            out.toByteArray().decodeToString()
        }
        return BackupPayload.decode(json)
    }

    fun isBackup(bytes: ByteArray) = bytes.size > MAGIC.size + 4 + SALT + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword() }
    }

    private fun Int.toBytes() = byteArrayOf((this ushr 24).toByte(), (this ushr 16).toByte(), (this ushr 8).toByte(), toByte())
    private fun ByteArray.toInt() = (this[0].toInt() and 0xff shl 24) or (this[1].toInt() and 0xff shl 16) or (this[2].toInt() and 0xff shl 8) or (this[3].toInt() and 0xff)
}
