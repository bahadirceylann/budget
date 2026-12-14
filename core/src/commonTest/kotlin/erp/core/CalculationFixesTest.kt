package erp.core

import erp.core.analysis.summary
import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** İnceleme raporundaki tarih ve hesap hatalarının regresyon testleri (2.1, 2.2, 2.5, 2.6, 2.7, 2.11, 2.13). */
class CalculationFixesTest {
    private fun st(cut: LocalDate, due: LocalDate, limit: Long? = null, avail: Long? = null, last4: String = "8022") =
        CardStatement(Bank.GARANTI, last4, cut, due, Money(100_000), Money(20_000), Money(0),
            creditLimit = limit?.let(::Money), availableLimit = avail?.let(::Money), transactions = emptyList())

    // 2.1 ----------------------------------------------------------------------------------------------

    @Test fun clampedCutDayIsNotCarriedForward() {
        // Kesim günü 31: Şubat ekstresi 28'inde kesilir, Mart yine 31'inde olmalı
        val jan = st(LocalDate(2027, 1, 31), LocalDate(2027, 2, 10))
        val feb = st(LocalDate(2027, 2, 28), LocalDate(2027, 3, 10))
        assertEquals(31, CardSchedule.derive(listOf(jan, feb)).cutDay)
        val next = CardSchedule.upcoming(feb, null, LocalDate(2027, 4, 1), listOf(jan, feb)).first()
        assertEquals(LocalDate(2027, 3, 31), next.cut)
    }

    @Test fun weekendShiftedDueDayIsNotCarriedForward() {
        // 20 Kasım Cuma; 20 Aralık Pazar → banka 21 Aralık Pazartesi gösterir. Sonraki ay yine 20 olmalı.
        val nov = st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20))
        val dec = st(LocalDate(2026, 12, 10), LocalDate(2026, 12, 21))
        assertEquals(20, CardSchedule.derive(listOf(nov, dec)).dueDay)
        assertEquals(LocalDate(2027, 1, 20), CardSchedule.upcoming(dec, null, LocalDate(2027, 2, 1), listOf(nov, dec)).first().due)
        // Geçmiş yoksa (tek ekstre) kayma bilinemez; ekstredeki gün kullanılır
        assertEquals(21, CardSchedule.derive(dec).dueDay)
    }

    @Test fun genuineDayChangeIsRespected() {
        // Kullanıcı bankadan kesimi 10'dan 15'e aldırdı: son ekstre ay sonu değil, yeni gün geçerli
        val nov = st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20))
        val dec = st(LocalDate(2026, 12, 15), LocalDate(2026, 12, 25))
        assertEquals(CardCycle(15, 25), CardSchedule.derive(listOf(nov, dec)))
    }

    // 2.2 ----------------------------------------------------------------------------------------------

    @Test fun futureGoalDepositDoesNotCountAsThisMonth() {
        val today = LocalDate(2026, 12, 3)
        fun goal(depositDate: LocalDate) = PurchaseGoal("g", "Koltuk", Money(12_000_00), targetDate = LocalDate(2027, 6, 30),
            deposits = listOf(GoalDeposit(depositDate, Money(3_000_00))), createdAt = LocalDate(2026, 10, 1))
        // Haziran'a yazılmış birikim "bu ay ayrılan" sayılmamalı: önceden ayrılmış birikimle aynı sonucu vermeli
        assertEquals(GoalPlanner.monthlyNeed(goal(LocalDate(2026, 11, 15)), today), GoalPlanner.monthlyNeed(goal(LocalDate(2027, 6, 1)), today))
    }

    // 2.5 ----------------------------------------------------------------------------------------------

    @Test fun limitUsageUsesOnlyCardsWithBothFigures() {
        val cards = listOf(
            st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), limit = 10_000_00, avail = 4_000_00, last4 = "1111"),
            st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), limit = 5_000_00, avail = null, last4 = "2222"),
            st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), limit = null, avail = 3_000_00, last4 = "3333"),
        )
        assertEquals(0.6, cards.summary().limitUsage, 1e-9)
        // Kullanılabilir limit limiti aşsa bile oran eksiye düşmez
        assertEquals(0.0, listOf(st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), limit = 1_000_00, avail = 1_500_00)).summary().limitUsage, 1e-9)
    }

    // 2.6, 2.7 -----------------------------------------------------------------------------------------

    @Test fun billEstimateDividesByMonthsWithData() {
        val nov = LocalDate(2026, 11, 15)
        val data = UserData(bills = listOf(Bill("b1", "Elektrik", BillType.ELECTRICITY, Money(900_00), nov, nov)))
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, emptyList(), emptyList()) { m, _ -> m }
        assertEquals(Money(900_00), plan.bills, "tek aylık veri varsa tahmin o ayın tutarı olmalı, üçte biri değil")
    }

    @Test fun subscriptionsWithoutRateAreReportedNotZeroed() {
        val d = LocalDate(2026, 12, 9)
        val data = UserData(subscriptions = listOf(
            Subscription("s1", "Müzik", Money(100_00), renewalAnchor = d),
            Subscription("s2", "Yazılım", Money(20_00), Currency.USD, renewalAnchor = d),
        ))
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, emptyList(), emptyList()) { m, c -> m.takeIf { c == Currency.TRY } }
        assertEquals(Money(100_00), plan.subscriptions)
        assertEquals(setOf(Currency.USD), plan.missingRates)
    }

    // 2.11 ---------------------------------------------------------------------------------------------

    @Test fun veryOldAnchorStillFindsTodaysCharge() {
        val anchor = LocalDate(2015, 1, 5) // haftalık, ~620 dönem önce
        val from = LocalDate(2026, 12, 1)
        val k = Cycle.WEEKLY.indexOnOrAfter(anchor, from)
        assertTrue(Cycle.WEEKLY.nth(anchor, k) >= from)
        assertTrue(Cycle.WEEKLY.nth(anchor, k - 1) < from)
        assertEquals(LocalDate(2026, 12, 7), Cycle.WEEKLY.nextOnOrAfter(anchor, from))
    }

    // 2.13 ---------------------------------------------------------------------------------------------

    @Test fun overAllocatedSharesNeverExceedTheBill() {
        val total = Money(1_000_00)
        val pct = Splitter.split(total, SplitMode.PERCENT, listOf(Participant(ME, 6000), Participant("ali", 6000)))
        assertEquals(total, pct.values.reduce(Money::plus))
        assertTrue(pct.values.none { it.isNegative })
        val amt = Splitter.split(total, SplitMode.AMOUNT, listOf(Participant(ME, 800_00), Participant("ali", 800_00)))
        assertEquals(total, amt.values.reduce(Money::plus))
        assertTrue(amt.values.none { it.isNegative })
        // Eksik kalan tutar eskisi gibi ilk katılımcıya yazılır
        assertEquals(Money(700_00), Splitter.split(total, SplitMode.AMOUNT, listOf(Participant(ME, 400_00), Participant("ali", 300_00)))[ME])
    }
}
