package erp.core.parse

import erp.core.model.*
import erp.core.text.TrText
import erp.core.text.TrText.AMOUNT

/**
 * İş Bankası (Maximum) kredi kartı hesap özeti. İki düzen okunur: eski (tarihler "gg/aa/yyyy", tutarlar Türkçe
 * "1.234,56") ve 2026'dan beri gelen yeni (başlıkta "gg/aa/yyyy", işlemlerde "gg.aa.yyyy", tutarlar İngilizce
 * "1,234.56" ve sonda işaret: "367.20-" borç, "10,165.56+" ödeme).
 */
object IsBankParser : StatementParser {
    override val bank = Bank.ISBANK

    override fun canParse(text: String) =
        ("isbank.com.tr" in text || "MAXIMUM" in text) && "Hesap Özeti Borcu" in text

    private val txLine = Regex(
        """^(\d{2}/\d{2}/\d{4}) (.+?) ($AMOUNT)(?: (\d+)/(\d+) taksidi \(($AMOUNT)\))?(?: (\d+,\d{2}))?$"""
    )
    /** Yeni düzen: "17.11.2026 PAYTR/VISCOTEKS (3/3 TK) 1,101.58 TL 367.20-" */
    private val txLineNew = Regex(
        """^(\d{2}\.\d{2}\.\d{4}) (.+?)(?: ([\d,]*\d\.\d{2}) TL)? ([\d,]*\d\.\d{2})([-+])$"""
    )
    private val installmentNew = Regex("""\s*\((\d+)/(\d+) TK\)""")
    private val rewardNew = Regex("""\s*KAZANILAN MAX[İI]PUAN:\s*([\d.,]+)""", RegexOption.IGNORE_CASE)
    private val foreign = Regex("""([\d.]*,\d+) ([A-Z]{3}) SATI""")
    private val interestSplit = Regex("""FZ:([\d,]+\.\d{2}) VR/FN:([\d,]+\.\d{2})""")

    override fun parse(text: String): CardStatement {
        fun date(label: String) = TrText.parseNumericDate(
            Regex("""$label: (\d{2}[./]\d{2}[./]\d{4})""").req(text, label).groupValues[1]
        )
        // Eski düzende "1.234,56", yenide "1,234.56"
        fun money(label: String) = Regex("""$label:? (-?[\d.,]*\d) TL""").find(text)?.let { TrText.parseLooseAmount(it.groupValues[1]) }

        val statementDate = date("Hesap Kesim Tarihi")
        val dueDate = date("Son Ödeme Tarihi")
        val next = Regex("""Bir Sonraki Hesap Kesim Tarihi: (\d{2}[./]\d{2}[./]\d{4})""").find(text)?.groupValues?.get(1)
        val nextDue = Regex("""Bir Sonraki Son Ödeme Tarihi: (\d{2}[./]\d{2}[./]\d{4})""").find(text)?.groupValues?.get(1)
        val totalDebt = money("Hesap Özeti Borcu") ?: throw StatementParseException("Hesap özeti borcu bulunamadı")
        val minPay = money("Ödenmesi Gereken Asgari Tutar") ?: throw StatementParseException("Asgari tutar bulunamadı")
        val prev = Regex("""HESAP ÖZETİ BAKİYENİZ \*+ ($AMOUNT)""").find(text)?.let { Money.parseTr(it.groupValues[1]) }
            // Yeni düzende devreden borç eksi işaretlidir ("Devir Bakiyesi: -50,819.58"): borç artı sayılır
            ?: Regex("""Devir Bakiyesi: ([-+]?)([\d.,]*\d)""").find(text)?.let { m ->
                TrText.parseLooseAmount(m.groupValues[2]).let { if (m.groupValues[1] == "-") it else -it }
            }
            ?: Money.ZERO
        val last4 = Regex("""Kart Numarası: \d{4}[ *]*\*[ *]*(\d{4})""").find(text)?.groupValues?.get(1) ?: "????"
        val minRate = Regex("""Asgari Ödeme Oranı: %([\d,]+)""").find(text)?.groupValues?.get(1)?.let(TrText::parsePercent)
        val rates = Regex("""Aylık %([\d,]+) %([\d,]+) %([\d,]+) %([\d,]+)""").find(text)?.groupValues?.let {
            // Sıra: alışveriş, nakit çekme, alışveriş gecikme, nakit gecikme
            InterestRates(TrText.parsePercent(it[1]), TrText.parsePercent(it[2]), TrText.parsePercent(it[3]), TrText.parsePercent(it[4]))
        }

        val txs = mutableListOf<StatementTransaction>()
        for (raw in text.lines()) {
            val line = TrText.squash(raw)
            val m = txLine.find(line) ?: run { parseNew(line)?.let { txs += it }; null } ?: continue
            val desc = m.groupValues[2]
            val folded = TrText.fold(desc)
            if ("MAXIPUAN ILAVE" in folded) continue // yalnızca puan bildirimi, tutar değil
            val date = TrText.parseNumericDate(m.groupValues[1])
            val amount = Money.parseTr(m.groupValues[3])

            // Faiz satırı: "FAIZ TUTARI FZ:1,384.61 VR/FN:415.38" → faiz ve vergi olarak ayrılır
            val split = interestSplit.find(desc)
            if (split != null) {
                val fz = Money.parseEn(split.groupValues[1])
                val tax = Money.parseEn(split.groupValues[2])
                // Banka yuvarlaması 1 kuruş fark bırakabilir; fark vergiye yazılır ki toplam ekstreyle tutsun
                if (kotlin.math.abs((fz + tax - amount).minor) <= 1L) {
                    txs += StatementTransaction(date, "Faiz", fz, TxType.INTEREST)
                    txs += StatementTransaction(date, "Faiz vergisi (KKDF + BSMV)", amount - fz, TxType.TAX)
                    continue
                }
            }

            val installment = if (m.groupValues[4].isNotEmpty())
                Installment(m.groupValues[4].toInt(), m.groupValues[5].toInt(), Money.parseTr(m.groupValues[6])) else null
            val fx = foreign.find(desc)?.let { ForeignAmount(it.groupValues[1].let { a -> if (a.startsWith(",")) "0$a" else a }, it.groupValues[2]) }
            val cleanDesc = fixMojibake(desc)
            txs += StatementTransaction(
                date = date,
                description = cleanDesc,
                amount = amount,
                type = Classifier.classify(cleanDesc, amount),
                installment = installment,
                foreign = fx,
                reward = m.groupValues[7].takeIf { it.isNotEmpty() }?.let(Money::parseTr),
            )
        }

        return CardStatement(
            bank = bank, cardLast4 = last4, statementDate = statementDate, dueDate = dueDate,
            totalDebt = totalDebt, minimumPayment = minPay, previousBalance = prev,
            creditLimit = money("Toplam Kart Limiti"), availableLimit = Regex("""Toplam Kullanılabilir Kart Limiti: (-?$AMOUNT) TL""").find(text)?.let { Money.parseTr(it.groupValues[1]) },
            nextStatementDate = next?.let(TrText::parseNumericDate), nextDueDate = nextDue?.let(TrText::parseNumericDate),
            rates = rates, minimumPaymentRatePercent = minRate,
            monthlyInstallmentTotal = Regex("""AYLIK TAKSİTLİ BORÇ TOPLAMI: ($AMOUNT)""").find(text)?.let { Money.parseTr(it.groupValues[1]) },
            remainingInstallmentTotal = Regex("""KALAN TAKSİTLİ BORÇ TOPLAMI: ($AMOUNT)""").find(text)?.let { Money.parseTr(it.groupValues[1]) },
            transactions = txs,
        )
    }

    /** Yeni düzenin işlem satırı; faiz satırı faiz ve vergi olarak ikiye ayrılır. */
    private fun parseNew(line: String): List<StatementTransaction>? {
        val m = txLineNew.find(line) ?: return null
        val date = TrText.parseNumericDate(m.groupValues[1])
        var desc = m.groupValues[2]
        val value = Money.parseEn(m.groupValues[4])
        // "-" borcu artırır (harcama, faiz), "+" azaltır (ödeme, iade)
        val amount = if (m.groupValues[5] == "+") -value else value
        val split = interestSplit.find(desc)
        if (split != null) {
            val fz = Money.parseEn(split.groupValues[1])
            val tax = Money.parseEn(split.groupValues[2])
            if (kotlin.math.abs((fz + tax - amount).minor) <= 1L) return listOf(
                StatementTransaction(date, "Faiz", fz, TxType.INTEREST),
                StatementTransaction(date, "Faiz vergisi (KKDF + BSMV)", amount - fz, TxType.TAX),
            )
        }
        val inst = installmentNew.find(desc)
        val installment = inst?.let { i ->
            val total = m.groupValues[3].takeIf { it.isNotEmpty() }?.let(Money::parseEn) ?: (value * i.groupValues[2].toInt())
            Installment(i.groupValues[1].toInt(), i.groupValues[2].toInt(), total)
        }
        if (inst != null) desc = desc.replace(installmentNew, " ")
        val reward = rewardNew.find(desc)?.groupValues?.get(1)?.let(TrText::parseLooseAmount)
        desc = TrText.squash(fixMojibake(desc.replace(rewardNew, "")))
        val fx = foreign.find(desc)?.let { ForeignAmount(it.groupValues[1].let { a -> if (a.startsWith(",")) "0$a" else a }, it.groupValues[2]) }
        return listOf(StatementTransaction(date, desc, amount, Classifier.classify(desc, amount), installment, fx, reward = reward))
    }

    /** PDF'te UTF-8'i Latin-1 sanarak yazılmış harfler ("FAT.Ã?DE" → "FAT.ÖDE"). */
    private fun fixMojibake(s: String): String = s
        .replace("Ä°", "İ").replace("Ä±", "ı").replace("Ã–", "Ö").replace("Ã¶", "ö").replace("Ã¼", "ü").replace("Ãœ", "Ü")
        .replace("Ã§", "ç").replace("Ã‡", "Ç").replace("ÅŸ", "ş").replace("Åž", "Ş").replace("ÄŸ", "ğ").replace("Äž", "Ğ")
        .replace(Regex("Ã[?\u0096\uFFFD]"), "Ö")
}
