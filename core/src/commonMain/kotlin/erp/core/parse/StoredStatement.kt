package erp.core.parse

import erp.core.model.Bank
import erp.core.model.CardStatement
import kotlinx.serialization.json.Json

/**
 * Yapay zekâyla okunmuş ekstrenin saklanan hâli. Diğer ekstreler ham metinleriyle saklanır ve her açılışta
 * yeniden okunur; görüntü ya da PDF'ten yapay zekâyla okunan ekstre ise ancak bir ücret ödenerek ve her seferinde
 * aynı çıkacağı garanti olmadan yeniden okunabilir. Bu yüzden okunmuş hâli (işlemleriyle) JSON olarak, bir
 * işaret satırının ardından "ham metin" yerine saklanır; okuyucusu her zaman aynı sonucu verir.
 */
object StoredStatementParser : StatementParser {
    const val MARKER = "#BUDGET-EKSTRE-JSON 1"
    override val bank = Bank.OTHER

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false; coerceInputValues = true }

    override fun canParse(text: String) = text.trimStart().startsWith(MARKER)

    override fun parse(text: String): CardStatement {
        val body = text.trimStart().removePrefix(MARKER).trim()
        return runCatching { json.decodeFromString(CardStatement.serializer(), body) }
            .getOrElse { throw StatementParseException("Saklanan ekstre bozuk: ${it.message}") }
    }

    fun write(st: CardStatement): String = MARKER + "\n" + json.encodeToString(CardStatement.serializer(), st)
}
