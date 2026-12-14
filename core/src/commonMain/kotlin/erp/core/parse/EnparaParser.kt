package erp.core.parse

import erp.core.model.*
import erp.core.text.TrText
import erp.core.text.TrText.AMOUNT

/**
 * Enpara kredi kartı ekstresi.
 * Not: Enpara PDF'lerinde bazı Türkçe harfler metin çıkarımında kayboluyor
 * ("Ödeme" → "deme"), bu yüzden kalıplar bu harflere dayanmıyor.
 */
object EnparaParser : StatementParser {
    override val bank = Bank.ENPARA

    override fun canParse(text: String) = "Enpara Bank" in text && "Ekstre borcu" in text

    private val txLine = Regex("""^(\d{2}/\d{2}/\d{4})\s+(.+?)\s+(-\s*)?(\d{1,3}(?:\.\d{3})*,\d{2}) TL$""")
    private val datedNoAmount = Regex("""^(\d{2}/\d{2}/\d{4})\s+(.+)$""")

    /**
     * Enpara PDF'lerinde bazı Türkçe harfler metne kontrol karakteri olarak çıkıyor ve hangi
     * kodun hangi harf olduğu fonta göre değişiyor. Bu yüzden önce hepsi [LOST] ile işaretlenir,
     * bilinen kelimeler onarılır, kalanlar silinir.
     */
    private const val LOST = '\uFFFD'
    private val controlChars = Regex("[\\x00-\\x08\\x0B-\\x1F\\t]")
    private val repairs = listOf(
        Regex("(^|\\s)${LOST}deme") to "$1Ödeme",
        Regex("Cep ${LOST}ubesi") to "Cep Şubesi",
        Regex("Al\u0131${LOST}veri${LOST}") to "Alışveriş",
        Regex("ve ${LOST}?cretlerin") to "ve ücretlerin",
        Regex("${LOST}") to "",
        Regex("\\*$") to "",
    )

    private fun repair(desc: String) = TrText.squash(repairs.fold(desc) { acc, (r, v) -> acc.replace(r, v) })

    override fun parse(text: String): CardStatement {
        // Kaybolan harf bazen satır başı (\r) olarak çıkıyor ve satırı bölüyor ("GES B\rLG\r S\rSTEMLER"):
        // satır sonları yalnızca \n (ya da \r\n) sayılır, tek başına \r kayıp harftir
        val lines = text.replace("\r\n", "\n").replace('\r', LOST).split('\n').map { it.replace(controlChars, LOST.toString()).trim() }

        val statementDate = TrText.parseNumericDate(Regex("""Ekstre tarihi (\d{2}/\d{2}/\d{4})""").req(text, "ekstre tarihi").groupValues[1])
        val dueDate = TrText.parseNumericDate(Regex("""Son\s+\S*\s*deme tarihi (\d{2}/\d{2}/\d{4})""").req(text, "son ödeme tarihi").groupValues[1])
        val totalDebt = Money.parseTr(Regex("""Ekstre borcu ($AMOUNT) TL""").req(text, "ekstre borcu").groupValues[1])
        val minPay = Money.parseTr(Regex("""inimum\s+\S*\s*deme tutar\S* ($AMOUNT) TL""").req(text, "minimum ödeme").groupValues[1])
        val limit = Regex("""Kart limiti ($AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) }
        val avail = Regex("""Kullan\S+ kart limiti (-?$AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) }
        val last4 = Regex("""Kart numaras\S* \d{4} [\d*]{2}\*\* \*{4} (\d{4})""").find(text)?.groupValues?.get(1) ?: "????"
        val prev = Regex("""ekstre bakiyeniz ($AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) } ?: Money.ZERO
        val next = Regex("""sonraki ekstrenizin tarihi (\d{2}/\d{2}/\d{4}), son \S*\s*deme tarihi ise (\d{2}/\d{2}/\d{4})""").find(text)
        val rates = Regex("""Ayl\S+ %([\d,]+) %([\d,]+) %([\d,]+) %([\d,]+) %([\d,]+)""").find(text)?.groupValues?.let {
            // Sıra: alışveriş, nakit avans, taksitli nakit avans, alışveriş gecikme, nakit avans gecikme
            InterestRates(TrText.parsePercent(it[1]), TrText.parsePercent(it[2]), TrText.parsePercent(it[4]), TrText.parsePercent(it[5]))
        }

        val txs = mutableListOf<StatementTransaction>()
        var i = 0
        while (i < lines.size) {
            var line = lines[i]
            // Açıklaması iki satıra bölünmüş işlemler: "10/11/2026 Faiz ve" + "ücretlerin BSMV'si* 40,86 TL"
            // En fazla iki devam satırı eklenir; devam satırı tarihle başlıyorsa başka bir işlemdir, birleştirilmez
            if (datedNoAmount.matches(line) && !txLine.matches(TrText.squash(line))) {
                var joined = line
                for (k in 1..2) {
                    val next = lines.getOrNull(i + k) ?: break
                    if (next.startsWith("Sayfa") || datedNoAmount.matches(next)) break
                    joined = "$joined $next"
                    if (txLine.matches(TrText.squash(joined))) { line = joined; i += k; break }
                }
            }
            txLine.find(TrText.squash(line))?.let { m ->
                val desc = repair(m.groupValues[2].trim())
                var amount = Money.parseTr(m.groupValues[4])
                if (m.groupValues[3].isNotEmpty()) amount = -amount
                txs += StatementTransaction(
                    date = TrText.parseNumericDate(m.groupValues[1]),
                    description = desc,
                    amount = amount,
                    type = Classifier.classify(desc, amount),
                )
            }
            i++
        }

        return CardStatement(
            bank = bank, cardLast4 = last4, statementDate = statementDate, dueDate = dueDate,
            totalDebt = totalDebt, minimumPayment = minPay, previousBalance = prev,
            creditLimit = limit, availableLimit = avail,
            nextStatementDate = next?.groupValues?.get(1)?.let(TrText::parseNumericDate),
            nextDueDate = next?.groupValues?.get(2)?.let(TrText::parseNumericDate),
            rates = rates, transactions = txs,
        )
    }
}
