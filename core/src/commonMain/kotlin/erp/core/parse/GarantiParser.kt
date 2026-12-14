package erp.core.parse

import erp.core.model.*
import erp.core.text.TrText
import erp.core.text.TrText.AMOUNT
import erp.core.text.TrText.MONTH_NAMES

/** Garanti BBVA (Bonus) kredi kartı ekstresi. */
object GarantiParser : StatementParser {
    override val bank = Bank.GARANTI

    override fun canParse(text: String) =
        ("Garanti" in text || "Bonus" in text) && "Dönem Borcunuz" in text

    private const val DATE = """(\d{2}) ($MONTH_NAMES) (\d{4})"""
    private val txLine = Regex(
        "^$DATE (.+?) " +
            """(?:($AMOUNT)x(\d+)=($AMOUNT) (\d+)\.Taksit )?""" +
            """(?:(\d+,\d{2})-? )?""" +
            """(?:([\d.]*,\d+) ([A-Z]{3}) )?""" +
            """($AMOUNT)(\+)?$"""
    )
    private val headerLines = mapOf(
        "DÖNEM FAİZİ" to TxType.INTEREST,
        "KKDF + BSMV" to TxType.TAX,
    )

    override fun parse(text: String): CardStatement {
        fun textDate(label: String) = Regex("""$label $DATE""").req(text, label).groupValues
            .let { TrText.parseTextDate(it[1], it[2], it[3]) }
        fun money(label: String) = Regex("""$label ($AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) }

        val statementDate = textDate("Hesap Kesim Tarihi")
        val dueDate = textDate("Son Ödeme Tarihi")
        val totalDebt = money("Dönem Borcunuz") ?: throw StatementParseException("Dönem borcu bulunamadı")
        val minPay = money("Min. Ödeme Tutarı") ?: throw StatementParseException("Minimum ödeme bulunamadı")
        val prev = Regex("""DEVİR EDİLEN TUTAR ($AMOUNT)""").find(text)?.let { Money.parseTr(it.groupValues[1]) } ?: Money.ZERO
        val last4 = Regex("""Kart Numarası \d{4} [\d*]{2}\*\* \*{4} (\d{4})""").find(text)?.groupValues?.get(1) ?: "????"
        val next = Regex("""sonraki hesap kesiminiz $DATE \S+ ve son ödemeniz $DATE""").find(text)?.groupValues
        val avail = Regex("""kullanılabilir limitiniz ($AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) }
        val rates = Regex("""Aylık güncel faiz oranları: Akdi faiz: %([\d,]+) , Gecikme faizi: %([\d,]+), Nakit avans faizi: %([\d,]+),.*Nakit Avans Gecikme Faizi: %([\d,]+)""")
            .find(text)?.groupValues?.let {
                InterestRates(TrText.parsePercent(it[1]), TrText.parsePercent(it[3]), TrText.parsePercent(it[2]), TrText.parsePercent(it[4]))
            }

        val txs = mutableListOf<StatementTransaction>()
        var category: String? = null
        var inTransactions = false
        for (raw in text.lines()) {
            val line = TrText.squash(raw)
            if (line.isEmpty() || line == "bosluk") continue
            if (line.startsWith("İşlem Tarihi")) { inTransactions = true; continue }
            if (!inTransactions) continue
            if (line.startsWith("Toplam ")) { inTransactions = false; continue }

            val header = headerLines.entries.firstOrNull { line.startsWith(it.key + " ") }
            if (header != null) {
                val amt = Money.parseTr(line.removePrefix(header.key).trim().removeSuffix("+").removeSuffix("TL").trim())
                val label = if (header.value == TxType.INTEREST) "Dönem faizi" else "Faiz vergisi (KKDF + BSMV)"
                txs += StatementTransaction(statementDate, label, amt, header.value)
                continue
            }

            val m = txLine.find(line)
            if (m == null) {
                // İşlem değilse bankanın kategori başlığıdır (ör. "Süpermarket", "YURT DIŞI HARCAMALARINIZ")
                if (!line.startsWith("ÖNCEKİ") && !line.startsWith("BONUS PROGRAM") && !line.startsWith("Bonus Card")) {
                    category = line.removeSuffix(" HARCAMALARINIZ").let { if (it == "DİĞER") "Diğer" else it }
                        .let { if (it == "YURT DIŞI") "Yurt dışı" else it }
                }
                if (line.startsWith("BONUS PROGRAM ORTAKLARI'NDA")) category = null
                continue
            }
            val g = m.groupValues
            val desc = g[4]
            var amount = Money.parseTr(g[12])
            if (g[13] == "+") amount = -amount
            val installment = if (g[5].isNotEmpty()) Installment(g[8].toInt(), g[6].toInt(), Money.parseTr(g[7])) else null
            txs += StatementTransaction(
                date = TrText.parseTextDate(g[1], g[2], g[3]),
                description = desc,
                amount = amount,
                type = Classifier.classify(desc, amount),
                installment = installment,
                foreign = if (g[10].isNotEmpty()) ForeignAmount(g[10], g[11]) else null,
                bankCategory = category,
                reward = g[9].takeIf { it.isNotEmpty() }?.let(Money::parseTr)?.let { if (amount.isNegative) -it else it },
            )
        }

        return CardStatement(
            bank = bank, cardLast4 = last4, statementDate = statementDate, dueDate = dueDate,
            totalDebt = totalDebt, minimumPayment = minPay, previousBalance = prev,
            creditLimit = money("Kart Limiti"), availableLimit = avail,
            nextStatementDate = next?.let { TrText.parseTextDate(it[1], it[2], it[3]) },
            nextDueDate = next?.let { TrText.parseTextDate(it[4], it[5], it[6]) },
            rates = rates, transactions = txs,
        )
    }
}
