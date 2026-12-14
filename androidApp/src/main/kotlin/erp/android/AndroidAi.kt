package erp.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import erp.core.ai.AiException
import erp.core.ai.AiNoKeyException
import erp.core.ai.AiOfflineException
import erp.core.ai.AiTransport
import erp.core.ai.OpenRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer

/**
 * OpenRouter'a istek (Android). Anahtar her istekte [key]'den okunur; uygulamaya gömülü değildir.
 * Ağ hatası [AiOfflineException] olur: belge okuma cihazdaki okuyuculara döner.
 */
class AndroidAiTransport(private val key: () -> String?) : AiTransport {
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
            c.setRequestProperty("X-Title", "Budget")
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

/** Görüntüyü modele gidecek boyuta getirir: uzun kenar en fazla 2000 px, JPEG (HEIC dahil). Açılamazsa null. */
fun imageForAi(bytes: ByteArray): OpenRouter.Part.Image? = runCatching {
    val bitmap: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 2000) {
                val scale = 2000.0 / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scale = minOf(1.0, 2000.0 / maxOf(src.width, src.height))
        Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
    }
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
    OpenRouter.Part.Image(out.toByteArray(), "image/jpeg")
}.getOrNull()
