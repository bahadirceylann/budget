package erp.core.ai

import erp.core.text.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/**
 * OpenRouter'ın sohbet uç noktası (OpenAI uyumlu). Bu dosya yalnızca isteği kurar ve yanıtı çözer; ağ işini
 * platform yapar ([AiTransport]). Böylece çekirdek ağsız sınanır, anahtar da çekirdeğe hiç girmez.
 *
 * Bütün yapay zekâ işleri tek modelle yapılır: ölçümlerde Haiku 5.5 ekran görüntülerinin ve ekstrelerin
 * tamamını doğru okudu, daha büyük modellerden ucuz ve hızlı çıktı.
 */
object OpenRouter {
    const val URL = "https://openrouter.ai/api/v1/chat/completions"
    const val MODEL = "anthropic/claude-haiku-5.5"

    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    /** Mesajın içeriğindeki bir parça: metin, görüntü ya da PDF. */
    sealed interface Part {
        data class Text(val text: String) : Part
        /** [mime]: image/jpeg, image/png, image/webp ya da image/gif (modelin kabul ettikleri). */
        class Image(val bytes: ByteArray, val mime: String) : Part
        class Pdf(val bytes: ByteArray, val name: String = "belge.pdf") : Part
    }

    fun dataUrl(mime: String, bytes: ByteArray) = "data:$mime;base64," + Base64.Default.encode(bytes)

    fun content(parts: List<Part>): JsonElement {
        // Tek metin parçası düz dize olarak gider (araç çağırmalı sohbetlerde en yaygın biçim)
        (parts.singleOrNull() as? Part.Text)?.let { return JsonPrimitive(it.text) }
        return buildJsonArray {
            parts.forEach { p ->
                add(when (p) {
                    is Part.Text -> buildJsonObject { put("type", "text"); put("text", p.text) }
                    is Part.Image -> buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", dataUrl(p.mime, p.bytes)) })
                    }
                    is Part.Pdf -> buildJsonObject {
                        put("type", "file")
                        put("file", buildJsonObject { put("filename", p.name); put("file_data", dataUrl("application/pdf", p.bytes)) })
                    }
                })
            }
        }
    }

    fun message(role: String, parts: List<Part>) = buildJsonObject { put("role", role); put("content", content(parts)) }
    fun message(role: String, text: String) = message(role, listOf(Part.Text(text)))

    /**
     * İstek gövdesi. [schema] verilirse yanıt o JSON şemasına uymak zorundadır; [tools] verilirse model araç
     * çağırabilir. Sıcaklık 0: aynı belge her seferinde aynı okunsun.
     */
    fun request(
        messages: List<JsonObject>,
        schema: Pair<String, JsonObject>? = null,
        tools: List<JsonObject> = emptyList(),
        maxTokens: Int? = null,
        temperature: Double = 0.0,
    ): String = buildJsonObject {
        put("model", MODEL)
        put("messages", JsonArray(messages))
        put("temperature", temperature)
        maxTokens?.let { put("max_tokens", it) }
        schema?.let { (name, s) ->
            put("response_format", buildJsonObject {
                put("type", "json_schema")
                put("json_schema", buildJsonObject { put("name", name); put("strict", true); put("schema", s) })
            })
        }
        if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        // Yalnızca veri saklamayan sağlayıcılar; ücret bilgisi yanıtta gelsin
        put("provider", buildJsonObject { put("data_collection", "deny") })
        put("usage", buildJsonObject { put("include", true) })
    }.toString()

    /** Yanıttaki ilk seçenek: metin, araç çağrıları ve ücret (ABD doları). */
    class Reply(val text: String?, val toolCalls: List<ToolCall>, val costUsd: Double?, val message: JsonObject)

    data class ToolCall(val id: String, val name: String, val arguments: JsonObject)

    fun parseReply(body: String): Reply {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { throw AiException(tr("Yapay zekâ yanıtı okunamadı.", "Could not read the AI response.")) }
        root["error"]?.takeIf { it !is JsonNull }?.let { e -> throw errorOf(e, null) }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw AiException(tr("Yapay zekâ boş yanıt verdi.", "The AI returned an empty response."))
        val msg = choice["message"] as? JsonObject ?: JsonObject(emptyMap())
        val calls = (msg["tool_calls"] as? JsonArray).orEmpty().mapNotNull { c ->
            val o = c as? JsonObject ?: return@mapNotNull null
            val f = o["function"] as? JsonObject ?: return@mapNotNull null
            val args = (f["arguments"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { "{}" }
            ToolCall(
                (o["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                (f["name"] as? JsonPrimitive)?.contentOrNull ?: "",
                runCatching { json.parseToJsonElement(args).jsonObject }.getOrElse { JsonObject(emptyMap()) },
            )
        }
        val text = (msg["content"] as? JsonPrimitive)?.contentOrNull
        val cost = ((root["usage"] as? JsonObject)?.get("cost") as? JsonPrimitive)?.doubleOrNull
        return Reply(text, calls, cost, msg)
    }

    /** Şemalı yanıtın JSON nesnesi (bazı sağlayıcılar ```json çiti ekleyebiliyor). */
    fun parseJsonContent(reply: Reply): JsonObject {
        val t = reply.text?.trim() ?: throw AiException(tr("Yapay zekâ boş yanıt verdi.", "The AI returned an empty response."))
        val body = t.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { throw AiException(tr("Yapay zekânın yanıtı beklenen biçimde değil.", "The AI response was not in the expected format.")) }
    }

    /** HTTP hatası gövdesinden anlaşılır ileti. */
    fun errorOf(status: Int, body: String): AiException {
        val e = runCatching { json.parseToJsonElement(body).jsonObject["error"] }.getOrNull()
        return errorOf(if (e != null && e !is JsonNull) e else JsonPrimitive(body.take(200)), status)
    }

    private fun errorOf(e: JsonElement, status: Int?): AiException {
        val o = e as? JsonObject
        val code = status ?: (o?.get("code") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        val detail = ((o?.get("message") ?: e) as? JsonPrimitive)?.contentOrNull.orEmpty()
        return AiException(when (code) {
            401 -> tr("OpenRouter anahtarı geçersiz. Ayarlar'dan anahtarı kontrol edin.", "The OpenRouter key is invalid. Check it in Settings.")
            402 -> tr("OpenRouter hesabında kredi kalmadı. openrouter.ai'den kredi yükleyin.", "Your OpenRouter account is out of credit. Top up at openrouter.ai.")
            429 -> tr("Çok sık istek gönderildi; biraz sonra yeniden deneyin.", "Too many requests; try again shortly.")
            in 500..599 -> tr("Yapay zekâ hizmeti şu an yanıt vermiyor; biraz sonra yeniden deneyin.", "The AI service is not responding right now; try again shortly.")
            else -> tr("Yapay zekâ isteği başarısız: $detail", "AI request failed: $detail")
        }, code)
    }
}

/**
 * Ağ: OpenRouter'a bir istek gönderir, yanıt gövdesini döner. Anahtarı platform ekler (cihazın güvenli deposundan).
 * HTTP hatasında [OpenRouter.errorOf] ile [AiException], bağlantı yoksa [AiOfflineException] fırlatmalı.
 */
fun interface AiTransport {
    suspend fun post(body: String): String
}

open class AiException(message: String, val status: Int? = null) : Exception(message)

/** İnternet yok ya da sunucuya ulaşılamadı: belge okumada yerel okuyuculara dönülür. */
class AiOfflineException(message: String = tr("İnternet bağlantısı yok.", "No internet connection.")) : AiException(message)

/** Anahtar girilmemiş. */
class AiNoKeyException : AiException(tr("Yapay zekâ için Ayarlar'dan OpenRouter anahtarı girin.", "Enter an OpenRouter key in Settings to use AI."))

/** JSON şeması kurmak için küçük yardımcılar ("strict" şemalar: her alan zorunlu, fazlası yok). */
internal object Schema {
    fun obj(vararg props: Pair<String, JsonObject>, description: String? = null) = buildJsonObject {
        put("type", "object")
        description?.let { put("description", it) }
        put("additionalProperties", false)
        put("required", JsonArray(props.map { JsonPrimitive(it.first) }))
        put("properties", JsonObject(props.toMap()))
    }

    private fun type(name: String, nullable: Boolean): JsonElement =
        if (nullable) JsonArray(listOf(JsonPrimitive(name), JsonPrimitive("null"))) else JsonPrimitive(name)

    fun str(description: String? = null, nullable: Boolean = false, enum: List<String>? = null) = buildJsonObject {
        put("type", type("string", nullable))
        description?.let { put("description", it) }
        enum?.let { put("enum", JsonArray(it.map(::JsonPrimitive) + if (nullable) listOf(JsonNull) else emptyList())) }
    }

    fun bool(description: String? = null) = buildJsonObject { put("type", "boolean"); description?.let { put("description", it) } }
    fun int(description: String? = null, nullable: Boolean = false) = buildJsonObject {
        put("type", type("integer", nullable)); description?.let { put("description", it) }
    }
    fun arr(items: JsonObject, description: String? = null) = buildJsonObject {
        put("type", "array"); description?.let { put("description", it) }; put("items", items)
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
internal fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.contentOrNull == "true"
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
internal fun JsonObject.arr(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
