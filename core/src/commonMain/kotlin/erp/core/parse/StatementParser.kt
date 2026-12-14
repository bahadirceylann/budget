package erp.core.parse

import erp.core.model.Bank
import erp.core.model.CardStatement

interface StatementParser {
    val bank: Bank
    /** Metin bu bankanın ekstresine mi ait? */
    fun canParse(text: String): Boolean
    fun parse(text: String): CardStatement
}

class StatementParseException(message: String) : Exception(message)

object StatementParsers {
    /**
     * Okuyucularda ayrıştırma sonucunu değiştiren her düzeltmede artırılır. Veritabanındaki eski
     * sürümle okunmuş ekstreler açılışta saklanan ham metinden yeniden ayrıştırılır.
     */
    const val VERSION = 4

    val all: List<StatementParser> = listOf(StoredStatementParser, erp.core.io.CsvStatementParser, GarantiParser, IsBankParser, EnparaParser)

    fun detect(text: String): StatementParser? = all.firstOrNull { it.canParse(text) }

    fun parse(text: String): CardStatement =
        (detect(text) ?: throw StatementParseException(UNKNOWN_BANK))
            .parse(text)

    /**
     * Aynı PDF'in farklı yollarla çıkarılmış metinlerinden en güveniliri: tutarları ekstre borcuyla tutanı,
     * yoksa ilk okunabileni seçer (telefonda PDFKit'in metin sırası bankaya göre değişebiliyor).
     * Seçilen ekstre ve saklanacak ham metni döner; hiçbiri okunamazsa ilk hatayı fırlatır.
     */
    fun parseBest(candidates: List<String>): Pair<CardStatement, String> {
        val results = candidates.filter { it.isNotBlank() }.map { t -> runCatching { parse(t) } to t }
        results.firstOrNull { (r, _) -> r.getOrNull()?.reconciles == true }?.let { (r, t) -> return r.getOrThrow() to t }
        results.firstOrNull { (r, _) -> r.isSuccess }?.let { (r, t) -> return r.getOrThrow() to t }
        throw results.firstOrNull()?.first?.exceptionOrNull() ?: StatementParseException(UNKNOWN_BANK)
    }
}

/** Tanınmayan PDF için kullanıcıya gösterilen yönlendirme. */
val UNKNOWN_BANK: String get() = erp.core.text.tr(
    "Bu bankanın ekstre düzeni tanınmadı. Bankanızın internet şubesinden işlemleri Excel ya da CSV olarak indirip " +
        "\"Dosyadan içe aktar\" ile ekleyebilirsiniz.",
    "This bank's statement layout wasn't recognised. Download the transactions from your online banking as Excel or CSV " +
        "and add them with \"Import from file\".",
)

internal fun Regex.req(text: String, what: String): MatchResult =
    find(text) ?: throw StatementParseException(erp.core.text.tr("Ekstrede bulunamadı: $what", "Not found in statement: $what"))
