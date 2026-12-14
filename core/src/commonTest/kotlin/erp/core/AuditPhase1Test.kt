package erp.core

import erp.core.budget.*
import erp.core.io.Csv
import erp.core.io.CsvImport
import erp.core.io.CsvStatementParser
import erp.core.model.*
import erp.core.parse.LiveImport
import erp.core.parse.ScreenshotResult
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Denetim raporlarının Faz 1 maddeleri için regresyon testleri. */
class AuditPhase1Test {
    private fun tx(day: Int, desc: String, minor: Long, type: TxType = TxType.PURCHASE) =
        StatementTransaction(LocalDate(2026, 11, day), desc, Money(minor), type)

    private fun st(last4: String, date: Int, txs: List<StatementTransaction>, bank: Bank = Bank.GARANTI, liveOf: String? = null) =
        CardStatement(bank, last4, LocalDate(2026, 11, date), LocalDate(2026, 11, 30), Money(0), Money(0), Money(0),
            transactions = txs, liveOf = liveOf)

    // ---- Savant F2: aynı kişi iki kez eklenince kuruşlar kaybolmasın
    @Test fun duplicateParticipantKeepsTheWholeAmount() {
        val shares = Splitter.split(Money(10_001), SplitMode.EQUAL, listOf(Participant("a"), Participant("a"), Participant(ME)))
        assertEquals(Money(10_001), Money(shares.values.sumOf { it.minor }))
        assertEquals(2, shares.size)
    }

    // ---- Savant F9: boş geçmiş anlaşılır hata versin
    @Test fun cardScheduleRejectsEmptyHistoryClearly() {
        val e = assertFailsWith<IllegalArgumentException> { CardSchedule.derive(emptyList()) }
        assertTrue("en az bir ekstre" in (e.message ?: ""))
    }

    // ---- Savant F5 / Antigravity 1.11: CSV tutar, tarih ve bakiye sütunu
    @Test fun csvAmountFormats() {
        assertEquals(Money(123_400), CsvImport.parseAmount("1,234"))
        assertEquals(Money(1_234_567_00), CsvImport.parseAmount("1,234,567"))
        assertEquals(Money(123), CsvImport.parseAmount("1,23"))
        assertEquals(Money(123_456), CsvImport.parseAmount("1.234,56"))
        assertEquals(Money(123_456), CsvImport.parseAmount("1,234.56"))
        assertEquals(Money(123_400), CsvImport.parseAmount("1.234"))
        assertEquals(Money(-5_000), CsvImport.parseAmount("-50,00"))
    }

    @Test fun csvDateWithTimeIsNotTruncated() {
        assertEquals(LocalDate(2026, 2, 1), CsvImport.parseDate("1.2.2026 14:30"))
        assertEquals(LocalDate(2026, 12, 31), CsvImport.parseDate("31.12.2026"))
    }

    @Test fun balanceColumnIsNotTakenAsAmount() {
        val text = "Date;Description;Value;Balance\n01.11.2026;MIGROS;-100,00;5.000,00\n02.11.2026;A101;-50,00;4.950,00\n"
        val p = CsvImport.preview(text, "Hesap", "1111")
        assertEquals(listOf(Money(10_000), Money(5_000)), p.statement.transactions.map { it.amount })
    }

    // ---- Savant S6 / Antigravity 5.9: formül enjeksiyonu ve \r
    @Test fun csvExportNeutralisesFormulas() {
        assertEquals("'=HYPERLINK(\"x\")".let { "\"" + it.replace("\"", "\"\"") + "\"" }, Csv.escape("=HYPERLINK(\"x\")"))
        assertEquals("'@SUM(A1)", Csv.escape("@SUM(A1)"))
        assertEquals("'+90 555", Csv.escape("+90 555"))
        assertEquals("-123,45", Csv.escape("-123,45"))
        assertEquals("MIGROS", Csv.escape("MIGROS"))
    }

    @Test fun liveFileSurvivesCarriageReturnInDescription() {
        val text = CsvStatementParser.writeLive("Kart", "1234", "GARANTI-1234", listOf(tx(5, "KAFE\rBAR", 5_000)))
        val parsed = CsvStatementParser.parse(text)
        assertEquals(1, parsed.transactions.size)
        assertEquals(Money(5_000), parsed.transactions.single().amount)
    }

    // ---- Antigravity 1.7: fatura / abonelik önerileri
    @Test fun billSeenInLiveAndRealStatementIsSuggestedOnce() {
        val bill = tx(10, "ENERJISA ELEKTRIK", 85_000)
        val real = st("1234", 20, listOf(bill))
        val live = st("1234", 25, listOf(bill), bank = Bank.OTHER, liveOf = "GARANTI-1234")
        val s = Detector.bills(listOf(real, live), UserData())
        assertEquals(1, s.size)
    }

    @Test fun twoPhoneBillsSameDaySameAmountStaySeparate() {
        val s = Detector.bills(listOf(st("1234", 20, listOf(tx(10, "TURKCELL HAT 1", 30_000), tx(10, "VODAFONE HAT 2", 30_000)))), UserData())
        assertEquals(2, s.size)
        // Biri yoksayılınca diğeri kalır
        val left = Detector.bills(listOf(st("1234", 20, listOf(tx(10, "TURKCELL HAT 1", 30_000), tx(10, "VODAFONE HAT 2", 30_000)))),
            UserData(dismissedSuggestions = setOf(s.first().key)))
        assertEquals(1, left.size)
    }

    @Test fun refundedChargeIsNotASubscriptionSuggestion() {
        val charged = st("1234", 20, listOf(tx(3, "NETFLIX.COM", 22_999)))
        assertEquals(1, Detector.subscriptions(listOf(charged), UserData()).size)
        val refunded = st("1234", 20, listOf(tx(3, "NETFLIX.COM", 22_999), tx(5, "NETFLIX.COM", -22_999, TxType.REFUND)))
        assertEquals(0, Detector.subscriptions(listOf(refunded), UserData()).size)
    }

    // ---- Antigravity 1.8: aynı bankanın iki kartı, kesim günü
    @Test fun twoCardsOfTheSameBankAreSeparateGroups() {
        val groups = LiveImport.groupByBank(listOf(
            ScreenshotResult(Bank.GARANTI, "1111", listOf(tx(20, "KAFE", 5_000))),
            ScreenshotResult(Bank.GARANTI, null, listOf(tx(19, "ECZANE", 7_000))),
            ScreenshotResult(Bank.GARANTI, "2222", listOf(tx(21, "MARKET", 20_000))),
        ))
        assertEquals(listOf("1111", "2222"), groups.map { it.cardLast4 })
        assertEquals(listOf(0, 1), groups.first().images)
    }

    @Test fun cutoffDayTransactionCountsOnlyIfInTheStatement() {
        val cutoff = LocalDate(2026, 11, 12)
        val inStatement = StatementTransaction(cutoff, "SABAH KAHVE", Money(5_000), TxType.PURCHASE)
        val evening = StatementTransaction(cutoff, "AKSAM YEMEK", Money(40_000), TxType.PURCHASE)
        val before = StatementTransaction(LocalDate(2026, 11, 11), "DUN", Money(1_000), TxType.PURCHASE)
        val plan = LiveImport.plan(listOf(inStatement, evening, before), cutoff, emptyList(), listOf(inStatement))
        assertEquals(listOf(LiveImport.Status.IN_STATEMENT, LiveImport.Status.NEW, LiveImport.Status.IN_STATEMENT), plan.map { it.status })
    }
}
