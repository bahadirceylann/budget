package erp.core.backup

import erp.core.budget.UserData
import erp.core.budget.cardKey
import erp.core.budget.txKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Taşınabilir yedek içeriği. Veritabanı anahtarından bağımsızdır: ekstrelerin ham metni,
 * bütçe verileri ve ayarlar düz bir yapıda tutulur; dosyaya yazılırken parolayla şifrelenir.
 * Ekstreler geri yüklenirken o anki okuyucuyla yeniden ayrıştırılır.
 */
@Serializable
data class BackupPayload(
    val format: Int = FORMAT,
    val createdAt: String,
    val statements: List<RawStatement>,
    val userData: UserData,
    /** Kart adları, kart durumları, tema gibi ayarlar. Makineye özgü ayarlar (yedek klasörü vb.) dahil edilmez. */
    val settings: Map<String, String> = emptyMap(),
) {
    @Serializable
    data class RawStatement(
        val rawText: String,
        val importedAt: String,
        /**
         * Son ayrıştırmadaki anahtarlar (telefonda). Okuyucu güncellenip anahtarlar değişirse kart ayarları ve
         * notlar bunlarla taşınır. Yalnızca önbellek: eski sürüm bu alanı düşürse de veri kaybolmaz.
         */
        val parsedAs: ParsedKeys? = null,
    )

    @Serializable
    data class ParsedKeys(val cardKey: String, val statementDate: String, val txKeys: List<String>) {
        companion object {
            fun of(st: erp.core.model.CardStatement) = ParsedKeys(
                st.cardKey(), st.statementDate.toString(), st.transactions.map { txKey(st.cardKey(), it) },
            )
        }
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /**
         * Bu sürümün yazdığı ve okuyabildiği en yüksek biçim. Yedeğe ya da [UserData]'ya alan eklendiğinde
         * [FORMAT] veya [UserData.VERSION] artırılmalı: eski uygulama yeni dosyayı açmayı reddeder,
         * bilmediği alanları sessizce düşürüp sonraki kayıtta silmez. 2: yapay zekâyla okunan ekstreler
         * (#BUDGET-EKSTRE-JSON); eski sürüm bunları okuyamaz.
         */
        const val FORMAT = 2

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

        /** Daha yeni bir sürümün dosyasıysa [NewerFormatException] fırlatır. */
        fun decode(text: String): BackupPayload {
            checkVersion(text)
            // Okunan dosyanın eski sürüm numaraları kayıtta yenisiyle yazılır (yoksa yükseltme hiç yerleşmezdi)
            return json.decodeFromString(serializer(), text).let { it.copy(format = FORMAT, userData = it.userData.copy(version = UserData.VERSION)) }
        }

        /** Tek bir ham ekstre kaydı (telefonda her ekstre kendi dosyasında durur). */
        fun encodeStatement(r: RawStatement): String = json.encodeToString(RawStatement.serializer(), r)
        fun decodeStatement(text: String): RawStatement = json.decodeFromString(RawStatement.serializer(), text)

        /** Sürüm denetimi yapmadan okur: yalnızca dosyayı salt okunur göstermek için. */
        fun decodeReadOnly(text: String): BackupPayload = json.decodeFromString(serializer(), text)

        private fun checkVersion(text: String) {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            val format = root["format"]?.jsonPrimitive?.intOrNull ?: 1
            val version = root["userData"]?.jsonObject?.get("version")?.jsonPrimitive?.intOrNull ?: 1
            if (format > FORMAT || version > UserData.VERSION) throw NewerFormatException()
        }

        /** Yedeğe alınan ayar anahtarlarının önekleri. */
        val PORTABLE_SETTINGS = listOf("card_label:", "card_state:", "theme", "language", "notif_off")

        /**
         * Masaüstü bazı taşınabilir ayarları "pref:" önekiyle saklar; yedekte öneksiz yazılır, geri yüklemede
         * öneke çevrilir. Yoksa dil ve bildirim tercihleri yedeğe hiç girmiyordu.
         */
        val PREFIXED_SETTINGS = mapOf("pref:language" to "language", "pref:notif_off" to "notif_off")

    }
}

/** Dosya, bu uygulamanın bilmediği alanlar içerebilecek daha yeni bir sürümle yazılmış. */
class NewerFormatException : IllegalStateException(erp.core.text.tr(
    "Bu dosya Budget'ın daha yeni bir sürümüyle oluşturulmuş. Verileriniz bozulmasın diye açılmadı; uygulamayı güncelleyin.",
    "This file was created by a newer version of Budget. It was not opened to protect your data; update the app.",
))

/** Geri yükleme sonucu. */
data class RestoreResult(val statements: Int, val failedStatements: Int, val subscriptions: Int, val bills: Int)
