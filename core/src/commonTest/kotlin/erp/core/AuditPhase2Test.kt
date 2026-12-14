package erp.core

import erp.core.analysis.PayoffSimulator
import erp.core.analysis.Stats
import erp.core.budget.*
import erp.core.io.CsvExport
import erp.core.io.CsvImport
import erp.core.io.CsvSubscriptionImport
import erp.core.model.*
import erp.core.text.TrText
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Denetim raporlarının Faz 2 maddeleri için regresyon testleri. */
class AuditPhase2Test {
    // ---- Savant F4: para ve yüzde ayrıştırma
    @Test fun moneyRoundsInsteadOfTruncating() {
        assertEquals(Money(1), Money.parseTr("0,005"))
        assertEquals(Money(-1), Money.parseTr("-0,005"))
        assertEquals(Money(123), Money.parseTr("1,234"))
        assertEquals(Money(123_456), Money.parseTr("1.234,56"))
    }

    @Test fun moneyRejectsOverflowAndGarbage() {
        assertFailsWith<NumberFormatException> { Money.parseTr("999999999999999999") }
        assertFailsWith<NumberFormatException> { Money.parseTr("1,2,3") }
        assertFailsWith<NumberFormatException> { Money.parseTr("12,3a") }
    }

    @Test fun percentWithDotIsDecimal() {
        assertEquals(3.25, TrText.parsePercent("3.25"))
        assertEquals(3.25, TrText.parsePercent("%3,25"))
        assertEquals(1234.5, TrText.parsePercent("1.234,5"))
    }

    // ---- Antigravity 1.14: elle girilen tutar
    @Test fun userAmountValidation() {
        assertEquals(Money(123_456), parseUserAmount("1.234,56"))
        assertEquals(Money(123_456), parseUserAmount("1234.56"))
        assertEquals(Money(125_000), parseUserAmount("₺1.250"))
        assertEquals(Money(85_000), parseUserAmount("850 TL"))
        assertEquals(Money(99), parseUserAmount(",99"))
        assertNull(parseUserAmount("1.234.56"), "bozuk noktalama 100 kat tutar olmasın")
        assertNull(parseUserAmount("-5"))
        assertNull(parseUserAmount("99999999999"))
        assertNull(parseUserAmount("abc"))
    }

    @Test fun quickGoalRejectsAbsurdMonthCount() {
        assertNull(GoalPlanner.parseQuick("Laptop 50000 999999 ay", LocalDate(2026, 12, 8)))
        assertEquals(LocalDate(2027, 6, 8), GoalPlanner.parseQuick("Laptop 50000 6 ay", LocalDate(2026, 12, 8))!!.second)
    }

    // ---- Antigravity 1.9: karma borç erken "bitmiyor" denmesin
    @Test fun mixedDebtThatShrinksIsPaidOff() {
        val debt = PayoffSimulator.Debt(Money(2_000_000), 2.0, cash = Money(1_000_000), cashRatePercent = 5.0)
        val r = PayoffSimulator.fixedPayment(debt, Money(100_000))
        assertTrue(r.paidOff, "nakit avans eridikçe ağırlıklı faiz düşer, borç kapanır")
    }

    @Test fun debtThatNeverShrinksStillStopsEarly() {
        val r = PayoffSimulator.fixedPayment(PayoffSimulator.Debt(Money(1_000_000), 5.0), Money(10_000))
        assertFalse(r.paidOff)
        assertEquals(1, r.months)
    }

    // ---- Antigravity 1.12: Şubat kırpması
    @Test fun movingAnOccurrenceKeepsTheEarlierStart() {
        val s = Subscription("s", "Kira", Money(100), renewalAnchor = LocalDate(2026, 1, 15))
        val moved = s.moveOccurrence(LocalDate(2026, 3, 15), LocalDate(2026, 3, 30))
        assertEquals(LocalDate(2026, 1, 30), moved.renewalAnchor)
    }

    // ---- Antigravity 1.11: abonelik dışa / içe aktarımında gün kaymasın
    @Test fun subscriptionCsvRoundTripKeepsAnchorAndMatchText() {
        val s = Subscription("s", "Spor", Money(50_000), renewalAnchor = LocalDate(2026, 1, 31), matchText = "MACFIT")
        val csv = CsvExport.subscriptions(listOf(s), LocalDate(2026, 2, 10))
        val back = CsvSubscriptionImport.parse(csv) { "n" }.first.single()
        assertEquals(LocalDate(2026, 1, 31), back.renewalAnchor)
        assertEquals("MACFIT", back.matchText)
    }

    @Test fun csvSignCanBeFlippedByTheUser() {
        val text = "Tarih;Açıklama;Tutar\n01.11.2026;MAAS;50.000,00\n02.11.2026;KIRA GELIRI;1.000,00\n03.11.2026;MIGROS;-100,00\n"
        val auto = CsvImport.preview(text, "Hesap", "1111")
        assertFalse(auto.flipped)
        val flipped = CsvImport.preview(text, "Hesap", "1111", flip = true)
        assertTrue(flipped.flipped)
        val migros = flipped.statement.transactions.single { "MIGROS" in it.description }
        assertEquals(Money(10_000), migros.amount)
        assertEquals(TxType.PURCHASE, migros.type)
    }

    // ---- Antigravity 1.13: hafta günü grafiği seçilen ayla biter
    @Test fun weekdayStatsRespectUpperBound() {
        val txs = listOf(
            StatementTransaction(LocalDate(2026, 11, 10), "A", Money(1_000), TxType.PURCHASE),
            StatementTransaction(LocalDate(2026, 12, 2), "B", Money(5_000), TxType.PURCHASE),
        )
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 12, 5), LocalDate(2026, 12, 15), Money(0), Money(0), Money(0), transactions = txs)
        val until = Stats.byWeekday(listOf(st), LocalDate(2026, 11, 1), LocalDate(2026, 12, 1))
        assertEquals(Money(1_000), Money(until.sumOf { it.minor }))
        assertEquals(Money(6_000), Money(Stats.byWeekday(listOf(st), LocalDate(2026, 11, 1)).sumOf { it.minor }))
    }

    // ---- Antigravity 1.13 / 3.7: istatistik nakit harcamaları da sayar
    @Test fun monthlyStatsIncludeCashSpending() {
        val cash = listOf(
            CashEntry("c1", LocalDate(2026, 10, 5), CashKind.SPEND, Money(20_000), category = SpendCategory.MARKET),
            CashEntry("c2", LocalDate(2026, 10, 6), CashKind.ADJUST, Money(99_999)),
        )
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 11, 5), LocalDate(2026, 11, 15), Money(0), Money(0), Money(0),
            transactions = listOf(StatementTransaction(LocalDate(2026, 11, 1), "MIGROS", Money(10_000), TxType.PURCHASE)))
        val m = Stats.monthly(listOf(st), emptyMap(), cash)
        assertEquals(listOf(LocalDate(2026, 10, 1), LocalDate(2026, 11, 1)), m.map { it.first })
        assertEquals(Money(20_000), m.first().second[SpendCategory.MARKET])
        // Ekstresi olmayan, yalnız nakit kullanan da istatistik görür
        assertEquals(1, Stats.monthly(emptyList(), emptyMap(), cash).size)
    }
}
