package erp.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import erp.core.ai.AiTransport
import erp.core.ai.OpenRouter
import erp.core.text.tr

/** OpenRouter anahtarının saklandığı yer. Anahtar uygulamaya gömülmez; kullanıcı Ayarlar'da girer. */
interface AiKeyStore {
    fun load(): String?
    /** null anahtarı siler. Başaramazsa hata fırlatır. */
    fun save(key: String?)
}

/**
 * Anahtarı cihazın veri anahtarıyla ([DataFileCipher]: iOS'ta Keychain, Android'de Keystore, Mac'te Anahtar Zinciri)
 * şifrelenmiş tek bir dosyada tutar. Yedeğe girmez: başka bir cihaza taşınmaz.
 */
class CipherAiKeyStore(
    private val cipher: DataFileCipher,
    private val read: () -> ByteArray?,
    private val write: (ByteArray?) -> Unit,
) : AiKeyStore {
    override fun load(): String? = runCatching { read()?.let(cipher::decode)?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
    override fun save(key: String?) = write(key?.let { cipher.encode(it) })
}

/**
 * Yapay zekâ özellikleri (belge okuma, asistan, aylık yorum) için ortak kapı: anahtar durumu, ağ taşıyıcısı ve
 * harcanan tutar. Anahtar yoksa belge okuma cihazdaki okuyuculara döner; asistan anahtar ister.
 */
class AiService(private val keys: AiKeyStore, makeTransport: (key: () -> String?) -> AiTransport) {
    private var key: String? = keys.load()

    /** Anahtar girilmiş mi (Ayarlar ve içe aktarma buna bakar). */
    var hasKey by mutableStateOf(key != null)
        private set

    val transport: AiTransport = makeTransport { key }

    /** Bu açılıştan beri harcanan tutar (ABD doları); Ayarlar'da gösterilir. */
    var spentUsd by mutableStateOf(0.0)
        private set

    /** Anahtarın sonu: ekranda tamamı gösterilmez. */
    val maskedKey: String? get() = key?.let { "••••" + it.takeLast(4) }

    fun setKey(value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() }
        keys.save(clean)
        key = clean
        hasKey = clean != null
    }

    fun record(costUsd: Double?) { if (costUsd != null && costUsd > 0) spentUsd += costUsd }

    companion object {
        val model get() = OpenRouter.MODEL

        /** OpenRouter anahtarları "sk-or-" ile başlar; yanlış yapıştırmayı erken yakalamak için. */
        fun looksLikeKey(s: String) = s.trim().let { it.startsWith("sk-or-") && it.length >= 20 && it.none(Char::isWhitespace) }

        fun costText(usd: Double): String =
            if (usd < 0.01) tr("1 sentten az", "less than 1 cent")
            else "$" + ((usd * 100).toLong() / 100.0).toString().let { if (it.substringAfter('.').length == 1) it + "0" else it }
    }
}
