package erp.android

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import erp.app.AppLock
import erp.app.BackupTooLargeException
import erp.app.CryptoPrimitives
import erp.app.DataFileCipher
import erp.core.text.tr
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Yedek ve veri dosyası şifrelemesi için Java şifreleme araçları (Android'de de aynı). */
object AndroidCrypto : CryptoPrimitives {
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

    /** Parça parça açar; sınır aşılınca durur (bozuk / kötü niyetli dosya belleği doldurmasın). */
    override fun gunzipLimited(data: ByteArray, maxBytes: Long): ByteArray = GZIPInputStream(ByteArrayInputStream(data)).use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size().toLong() + n > maxBytes) throw BackupTooLargeException()
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
}

/**
 * Veri dosyasının 32 baytlık anahtarı, Android Keystore'daki (dışarı alınamayan) bir AES anahtarıyla sarılıp
 * uygulamanın özel klasöründe durur. Keystore anahtarı cihazdan çıkmaz: dosyalar kopyalansa da okunamaz.
 */
class AndroidKeyStore(private val wrapped: File) : DataFileCipher.KeyStore {
    private val ks get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun load(): DataFileCipher.KeyStore.Result {
        if (!wrapped.exists()) return DataFileCipher.KeyStore.Result.Missing
        return try {
            val wrapKey = ks.getKey(ALIAS, null) as? SecretKey
                ?: return DataFileCipher.KeyStore.Result.Unavailable(tr("anahtar deposunda sarma anahtarı yok", "wrapping key missing from the keystore"))
            val bytes = wrapped.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(128, bytes.copyOfRange(0, IV)))
            DataFileCipher.KeyStore.Result.Found(c.doFinal(bytes, IV, bytes.size - IV))
        } catch (e: Exception) {
            DataFileCipher.KeyStore.Result.Unavailable(e.message ?: e.toString())
        }
    }

    override fun create(key: ByteArray) {
        val wrapKey = (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey)
        writeAtomically(wrapped, c.iv + c.doFinal(key))
    }

    private companion object {
        const val ALIAS = "budget-veri-anahtari"
        const val IV = 12
    }
}

/**
 * Uygulama kilidi: parmak izi / yüz ya da cihaz kilidi (PIN, desen). Android 9 ve üzeri; [authenticate] arka planda
 * çağrılır ve sistem penceresi kapanana kadar bekler.
 */
class AndroidLock(private val activity: () -> Activity?) : AppLock {
    /** Sistem hatası (izin, eksik servis) kilidi kurarken uygulamayı çökertmesin: kullanılamıyor sayılır. */
    override fun available(): Boolean = runCatching { check() }.getOrDefault(false)

    private fun check(): Boolean {
        val a = activity() ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!a.getSystemService(KeyguardManager::class.java).isDeviceSecure) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val r = a.getSystemService(BiometricManager::class.java)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            return r == BiometricManager.BIOMETRIC_SUCCESS
        }
        return true
    }

    override fun authenticate(reason: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val a = activity() ?: return false
        val done = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        a.runOnUiThread {
            runCatching {
                val builder = BiometricPrompt.Builder(a).setTitle("Budget").setDescription(reason)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                }
                builder.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { ok.set(true); done.countDown() }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done.countDown()
                })
            }.onFailure { done.countDown() }
        }
        done.await()
        return ok.get()
    }

    override val method: String get() = tr("parmak izi, yüz ya da telefonun ekran kilidi", "fingerprint, face or your phone's screen lock")
    override val whenAsked: String get() = tr("açılışta ve uygulamaya her dönüşte", "at launch and every time you come back to the app")
    override val unavailableHint: String get() = tr(
        "Bu telefonda ekran kilidi (PIN, desen ya da parola) tanımlı değil ya da Android sürümü 9'dan eski.",
        "This phone has no screen lock (PIN, pattern or password) or runs Android older than 9.",
    )
}

/**
 * Geçici dosyaya yazar, diske işler (fsync) ve hedefin üzerine tek adımda taşır.
 * Yarıda kalırsa hedef dosya eski hâliyle kalır; başaramazsa hata fırlatır.
 */
internal fun writeAtomically(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        java.io.FileOutputStream(tmp).use { out -> out.write(bytes); out.fd.sync() }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        tmp.delete() // başarıda zaten taşındı; hatada yarım geçici dosya kalmasın
    }
}

/** Uygulamanın kopyaladığı geçici dosya mı (seçilen belgenin önbellekteki kopyası)? */
internal fun Context.isTransient(path: String) = path.startsWith(File(cacheDir, "secilen").path)
