package erp.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Masaüstünde (ve JVM testlerinde) OpenRouter'a istek. Anahtar her istekte [key]'den okunur; yoksa
 * [AiNoKeyException]. Ağ hatası [AiOfflineException] olur: belge okuma yerel okuyuculara döner.
 */
class JvmAiTransport(private val key: () -> String?, private val title: String = "Budget") : AiTransport {
    override suspend fun post(body: String): String = withContext(Dispatchers.IO) {
        val k = key()?.trim()?.takeIf { it.isNotEmpty() } ?: throw AiNoKeyException()
        val c = URI(OpenRouter.URL).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 20_000
            c.readTimeout = 300_000
            c.setRequestProperty("Authorization", "Bearer $k")
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-Title", title)
            c.outputStream.use { it.write(body.toByteArray()) }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (status !in 200..299) throw OpenRouter.errorOf(status, text)
            text
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            throw AiOfflineException()
        } finally {
            c.disconnect()
        }
    }
}
