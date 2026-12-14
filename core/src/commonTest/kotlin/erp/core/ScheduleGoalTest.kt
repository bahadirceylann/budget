package erp.core

import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleGoalTest {
    private val today = LocalDate(2026, 12, 3)
    private fun st(cut: LocalDate, due: LocalDate, nextCut: LocalDate? = null, nextDue: LocalDate? = null) =
        CardStatement(Bank.GARANTI, "8022", cut, due, Money(100_000), Money(20_000), Money(0),
            nextStatementDate = nextCut, nextDueDate = nextDue, transactions = emptyList())

    @Test
    fun scheduleProjectsFromStatementDays() {
        // 10 Kasım kesim, 20 Kasım son ödeme (Cuma)
        val s = st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20))
        val up = CardSchedule.upcoming(s, null, LocalDate(2027, 2, 1))
        assertEquals(LocalDate(2026, 12, 10), up[0].cut)
        // 20 Aralık 2026 Pazar → 21 Aralık Pazartesi
        assertEquals(LocalDate(2026, 12, 21), up[0].due)
        assertEquals(LocalDate(2027, 1, 10), up[1].cut)
        assertEquals(LocalDate(2026, 12, 21), CardSchedule.nextDue(s, null, today))
    }

    @Test
    fun bankGivenNextDatesWinUnlessUserOverrides() {
        val s = st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), LocalDate(2026, 12, 11), LocalDate(2026, 12, 22))
        assertEquals(CyclePoint(LocalDate(2026, 12, 11), LocalDate(2026, 12, 22)), CardSchedule.upcoming(s, null, today).first())
        // Kullanıcı kesimi ayın 25'ine, son ödemeyi 5'ine aldı: son ödeme sonraki aya düşer
        val o = CardSchedule.upcoming(s, CardCycle(25, 5), LocalDate(2027, 2, 1))
        assertEquals(LocalDate(2026, 11, 25), o[0].cut)
        assertEquals(LocalDate(2026, 12, 7), o[0].due) // 5 Aralık Cumartesi → 7 Aralık Pazartesi
        assertEquals(LocalDate(2026, 12, 25), o[1].cut)
        assertEquals(LocalDate(2026, 12, 7), CardSchedule.nextDue(s, CardCycle(25, 5), today))
    }

    @Test
    fun dayIsClampedToMonthLength() {
        assertEquals(LocalDate(2027, 2, 28), CardSchedule.nextDay(LocalDate(2027, 1, 31), 31))
        assertEquals(LocalDate(2027, 3, 31), CardSchedule.nextDay(LocalDate(2027, 2, 28), 31))
    }

    @Test
    fun subscriptionNextRenewalCanBeMoved() {
        val s = Subscription("s", "Netflix", Money(22_999), renewalAnchor = LocalDate(2026, 9, 5))
        assertEquals(LocalDate(2026, 12, 5), s.nextRenewal(today))
        val moved = s.withNextRenewal(LocalDate(2026, 12, 15), today)
        assertEquals(LocalDate(2026, 12, 15), moved.nextRenewal(today))
        assertEquals(LocalDate(2027, 1, 15), Cycle.MONTHLY.nth(moved.renewalAnchor, 4))
        // Geçmişteki başlangıç korunur: tahsilat kontrolü eski ekstrelerde de aynı günü arar
        assertTrue(moved.renewalAnchor < today)
    }

    private fun goal(price: Long, target: LocalDate? = null, monthly: Long? = null, inst: Int = 1, deposits: List<GoalDeposit> = emptyList()) =
        PurchaseGoal("g", "Koltuk", Money(price), targetDate = target, monthlySaving = monthly?.let(::Money), installments = inst,
            deposits = deposits, createdAt = today)

    @Test
    fun monthlyNeedSplitsRemainingUntilTarget() {
        // Aralık → Haziran: 6 ay (Haziran dahil değil)
        val g = goal(60_000_00, LocalDate(2027, 6, 30), deposits = listOf(GoalDeposit(LocalDate(2026, 11, 1), Money(6_000_00))))
        assertEquals(Money(9_000_00), GoalPlanner.monthlyNeed(g, today))
        // Bu ay yatırılan pay bu ayın ihtiyacını değiştirmez, plan ayın başına göre kalır
        val g2 = g.copy(deposits = g.deposits + GoalDeposit(LocalDate(2026, 12, 2), Money(3_000_00)))
        assertEquals(Money(9_000_00), GoalPlanner.monthlyNeed(g2, today))
        assertEquals(Money(9_000_00), GoalPlanner.forMonth(listOf(g2), LocalDate(2026, 12, 1), today))
        assertEquals(Money(9_000_00), GoalPlanner.forMonth(listOf(g2), LocalDate(2027, 5, 1), today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(g2), LocalDate(2027, 6, 1), today))
        assertEquals(Money(6_000_00), GoalPlanner.forMonth(listOf(g2), LocalDate(2026, 11, 1), today))
    }

    @Test
    fun etaFromMonthlySavingAndInstallments() {
        val g = goal(25_000_00, monthly = 5_000_00)
        assertEquals(LocalDate(2027, 5, 1), GoalPlanner.eta(g, today))
        assertEquals(Money(5_000_00), GoalPlanner.forMonth(listOf(g), LocalDate(2027, 3, 1), today))
        assertNull(GoalPlanner.eta(goal(25_000_00), today))

        // 12 taksit, Mart'ta alınacak, 6.000 TL peşin birikmiş
        val t = goal(30_000_00, LocalDate(2027, 3, 15), inst = 12, deposits = listOf(GoalDeposit(today, Money(6_000_00))))
        assertEquals(Money(2_000_00), t.installmentAmount)
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(t), LocalDate(2027, 2, 1), today))
        assertEquals(Money(2_000_00), GoalPlanner.forMonth(listOf(t), LocalDate(2027, 3, 1), today))
        assertEquals(Money(2_000_00), GoalPlanner.forMonth(listOf(t), LocalDate(2028, 2, 1), today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(t), LocalDate(2028, 3, 1), today))
    }

    @Test
    fun quickEntryAndCategoryGuess() {
        val (e, d) = GoalPlanner.parseQuick("Koltuk takımı 45.000 haziran", today)!!
        assertEquals("Koltuk takımı", e.name); assertEquals(Money(45_000_00), e.amount); assertEquals(LocalDate(2027, 6, 30), d)
        val (e2, d2) = GoalPlanner.parseQuick("Laptop 60000 6 ay", today)!!
        assertEquals("Laptop", e2.name); assertEquals(LocalDate(2027, 6, 3), d2)
        assertNull(GoalPlanner.parseQuick("Diş tedavisi 12.500", today)!!.second)
        assertEquals(GoalCategory.HEALTH, GoalPlanner.guessCategory("Diş tedavisi"))
        assertEquals(GoalCategory.FURNITURE, GoalPlanner.guessCategory("Koltuk takımı"))
        assertEquals(GoalCategory.ELECTRONICS, GoalPlanner.guessCategory("MacBook Air"))
        assertEquals(GoalCategory.TRAVEL, GoalPlanner.guessCategory("Yurt dışı tatil"))
    }

    @Test
    fun undoRevertsGoalsAndCycles() {
        val before = UserData()
        val after = before.copy(goals = listOf(goal(1_000_00)), cardCycles = mapOf("GARANTI-8022" to CardCycle(15, 25)))
        val other = after.copy(incomes = listOf(Income("i", "Maaş", Money(1), 1)))
        val r = Undo.revert(before, after, other)
        assertTrue(r.goals.isEmpty()); assertTrue(r.cardCycles.isEmpty()); assertEquals(1, r.incomes.size)
    }

    @Test
    fun goalDueThisMonthOrOverdueIsBudgetedNow() {
        val today = LocalDate(2026, 12, 8)
        val dec = LocalDate(2026, 12, 1); val jan = LocalDate(2027, 1, 1)
        // "Koltuk 10000 aralık": hedef tarihi bu ayın sonu, tamamı bu ay ayrılmalı
        val g = PurchaseGoal("g", "Koltuk", Money(10_000_00), targetDate = LocalDate(2026, 12, 31), createdAt = today)
        assertEquals(Money(10_000_00), GoalPlanner.monthlyNeed(g, today))
        assertEquals(Money(10_000_00), GoalPlanner.forMonth(listOf(g), dec, today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(g), jan, today))
        // Tarihi geçmiş ama alınmamış hedef: kalan tutar bu aya düşer
        val late = g.copy(targetDate = LocalDate(2026, 10, 15))
        assertEquals(Money(10_000_00), GoalPlanner.forMonth(listOf(late), dec, today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(late), jan, today))
    }
}
