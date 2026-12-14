package erp.core

import erp.core.analysis.MerchantNormalizer
import erp.core.analysis.Stats
import erp.core.budget.*
import erp.core.io.CsvImport
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Claude denetim raporu Faz 2: hesaplama ve ayrıştırma düzeltmeleri (1.5, 1.6, 1.9–1.13, 1.16, 2.5). */
class ClaudeAuditPhase2Test {
    private fun tx(desc: String, amount: Long, date: LocalDate = LocalDate(2026, 12, 2)) =
        StatementTransaction(date, desc, Money(amount), TxType.PURCHASE)
    private fun st(vararg t: StatementTransaction, cut: LocalDate = LocalDate(2026, 12, 10)) =
        CardStatement(Bank.GARANTI, "1234", cut, LocalDate(cut.year, cut.month, 20), Money(0), Money(0), Money(0), transactions = t.toList())

    @Test
    fun onlyTrackedBillTypesLeaveFlexibleSpending() {
        val s = st(tx("CK BASKENT ELEKTRIK FAT.ODE.", 120_000), tx("TURKNET FATURA", 35_000))
        val elec = Bill("b", "Elektrik", BillType.ELECTRICITY, Money(120_000), LocalDate(2026, 11, 1), LocalDate(2026, 12, 2))
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), UserData(bills = listOf(elec)), listOf(s), listOf(s)) { m, _ -> m }
        assertEquals(Money(120_000), plan.bills)
        // Elektrik kayıttan sayılıyor; internet faturası kayıtlı değil, kart ödemesi kalan bütçeden düşmeli
        assertEquals(Money(35_000), plan.flexibleSpent)
    }

    @Test
    fun priceIncreaseUpdatesExistingSubscription() {
        val history = listOf(
            st(tx("SPOTIFY P1234", 5_999, LocalDate(2026, 9, 5)), cut = LocalDate(2026, 9, 10)),
            st(tx("SPOTIFY P1234", 7_999, LocalDate(2026, 10, 5)), cut = LocalDate(2026, 10, 10)),
            st(tx("SPOTIFY P1234", 7_999, LocalDate(2026, 11, 5)), cut = LocalDate(2026, 11, 10)),
        )
        val sub = Subscription("s", "Spotify", Money(5_999), renewalAnchor = LocalDate(2026, 9, 5), matchText = "SPOTIFY")
        val s = Detector.subscriptions(history, UserData(subscriptions = listOf(sub))).single()
        assertEquals("s", s.updates)
        assertEquals(Money(7_999), s.amount)
    }

    @Test
    fun secondSubscriptionOfSameServiceStaysNew() {
        // Eski tutar yeni tutarla birlikte çekilmeye devam ediyor: zam değil, ikinci abonelik
        val history = listOf(
            st(tx("APPLE.COM/BILL", 3_999, LocalDate(2026, 10, 5)), tx("APPLE.COM/BILL", 5_999, LocalDate(2026, 10, 7)), cut = LocalDate(2026, 10, 10)),
            st(tx("APPLE.COM/BILL", 3_999, LocalDate(2026, 11, 5)), tx("APPLE.COM/BILL", 5_999, LocalDate(2026, 11, 7)), cut = LocalDate(2026, 11, 10)),
        )
        val icloud = Subscription("i", "iCloud", Money(3_999), renewalAnchor = LocalDate(2026, 10, 5), matchText = "APPLE.COM")
        val found = Detector.subscriptions(history, UserData(subscriptions = listOf(icloud)))
        assertTrue(found.any { it.amount == Money(5_999) && it.updates == null })
    }

    @Test
    fun billPaidADayOffIsNotSuggestedAgain() {
        val s = st(tx("TURKNET FATURA", 35_000, LocalDate(2026, 12, 3)))
        val bill = Bill("b", "İnternet", BillType.INTERNET, Money(35_000), LocalDate(2026, 11, 1), LocalDate(2026, 12, 5),
            paidDate = LocalDate(2026, 12, 2), paidBy = ME)
        assertTrue(Detector.bills(listOf(s), UserData(bills = listOf(bill))).isEmpty())
    }

    @Test
    fun usStyleDatesAreDetectedPerColumn() {
        val csv = "Date,Description,Amount\n11/25/2026,COFFEE,10.00\n11/03/2026,BOOK,5.00\n"
        val dates = CsvImport.preview(csv, "Card", "").statement.transactions.map { it.date }
        assertEquals(listOf(LocalDate(2026, 11, 25), LocalDate(2026, 11, 3)), dates)
        // Türk biçimi değişmedi
        assertEquals(LocalDate(2026, 3, 11), CsvImport.parseDate("11.03.2026"))
        assertNull(CsvImport.parseDate("01.01.0001"))
    }

    @Test
    fun monthlyStatsAreBoundedToTenYears() {
        val s = st(tx("MIGROS", 1_000, LocalDate(1991, 1, 5)), tx("MIGROS", 1_000, LocalDate(2026, 12, 2)))
        assertTrue(Stats.monthly(listOf(s), emptyMap()).size <= 121)
    }

    @Test
    fun shortKeywordsMatchWholeWordsOnly() {
        fun cat(d: String) = Categorizer.guess(d)
        assertNotEquals(SpendCategory.TRAVEL, cat("HEALTHY FOODS"))
        assertNotEquals(SpendCategory.FOOD, cat("PUBG MOBILE"))
        assertNotEquals(SpendCategory.TRANSPORT, cat("ALISVERIS TAKSIT"))
        assertNotEquals(SpendCategory.DONATION, cat("SISTEMATIK YAZILIM"))
        assertEquals(SpendCategory.TRAVEL, cat("THY ISTANBUL"))
        assertEquals(SpendCategory.TRANSPORT, cat("TAKSI DURAGI"))
    }

    @Test
    fun gasCompaniesKeepTheirOwnNames() {
        assertEquals("İGDAŞ", MerchantNormalizer.normalize("IGDAS DOGALGAZ FAT.ODE"))
        assertEquals("Başkent Doğalgaz", MerchantNormalizer.normalize("100005739828 BASKENT DOGALGA FAT.ÖDE."))
    }

    @Test
    fun diskIsNotDental() {
        assertNotEquals(GoalCategory.HEALTH, GoalPlanner.guessCategory("Harici disk"))
        assertEquals(GoalCategory.HEALTH, GoalPlanner.guessCategory("Diş tedavisi"))
    }

    @Test
    fun dueDatesSkipPublicHolidays() {
        assertEquals(LocalDate(2026, 10, 30), CardSchedule.shiftToWeekday(LocalDate(2026, 10, 29)))   // Cumhuriyet Bayramı
        assertEquals(LocalDate(2026, 5, 4), CardSchedule.shiftToWeekday(LocalDate(2026, 5, 1)))        // 1 Mayıs Cuma
        assertEquals(LocalDate(2026, 3, 23), CardSchedule.shiftToWeekday(LocalDate(2026, 3, 20)))      // Ramazan Bayramı
        assertEquals(LocalDate(2026, 12, 2), CardSchedule.shiftToWeekday(LocalDate(2026, 12, 2)))
    }
}
