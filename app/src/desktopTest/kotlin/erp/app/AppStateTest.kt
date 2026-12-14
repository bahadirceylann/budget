package erp.app

import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Arayüz mantığının (palet, geri alma, hatırlatmalar, kategoriler) Compose çizmeden test edilmesi. */
class AppStateTest {
    private class MemPrefs : Prefs {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private val today = LocalDate(2026, 12, 3)
    private fun statement() = CardStatement(
        Bank.GARANTI, "8022", LocalDate(2026, 11, 10), LocalDate(2026, 12, 4), Money(100_000), Money(20_000), Money(0),
        transactions = listOf(
            StatementTransaction(LocalDate(2026, 11, 2), "ESINTI CAFE ANKARA TR", Money(5_000), TxType.PURCHASE),
            StatementTransaction(LocalDate(2026, 11, 3), "MIGROS", Money(25_000), TxType.PURCHASE),
            StatementTransaction(LocalDate(2026, 11, 10), "Dönem faizi", Money(4_000), TxType.INTEREST),
        ),
    )
    private fun state(prefs: Prefs = MemPrefs()) = AppState(today, prefs = prefs).apply { add(statement()) }

    @Test
    fun quickEntryInPaletteCreatesSubscriptionAndBill() {
        val s = state()
        val actions = paletteActions(s, "spotify 59,99")
        assertTrue(actions.first().fromQuery)
        actions.first { "abonelik" in it.title.lowercase() }.run()
        assertEquals("Spotify", s.data.subscriptions.single().name)
    }

    @Test
    fun paletteAnswersQuestions() {
        val s = state()
        val spend = paletteAnswers(s, "geçen ay ne kadar harcadım")
        assertTrue(spend.any { "300,00" in it.title }, spend.map { it.title }.toString())
        assertTrue(paletteAnswers(s, "bu yıl faize ne kadar ödedim").any { "40,00" in it.title })
        assertTrue(paletteAnswers(s, "geçen ay market ne kadar").any { "Market" in it.title && "250,00" in it.title })
    }

    @Test
    fun categoryChangeIsLearnedAndUndoIsChangeBased() {
        val s = state()
        val cafe = statement().transactions[0]
        assertEquals(SpendCategory.FOOD, s.categoryOf(cafe))
        s.setCategory(cafe, SpendCategory.ENTERTAINMENT)
        val undo = s.notice!!.action!!
        s.saveIncome(Income("i", "Maaş", Money(10)))       // araya başka bir değişiklik
        assertEquals(SpendCategory.ENTERTAINMENT, s.categoryOf(cafe))
        undo()
        assertEquals(SpendCategory.FOOD, s.categoryOf(cafe))
        assertEquals(1, s.data.incomes.size)                // sonraki değişiklik korunur
    }

    @Test
    fun remindersAreShownOncePerDay() {
        val prefs = MemPrefs()
        val s = state(prefs)
        val first = s.pendingReminders()
        assertTrue(first.any { "kart ödemesi" in it.second && "yarın" in it.second }, first.toString())
        assertEquals(emptyList(), s.pendingReminders())
        prefs.set("notify", "0")
        assertEquals(emptyList(), AppState(today, prefs = prefs).apply { add(statement()) }.pendingReminders())
    }

    @Test
    fun cardPaymentReducesRemaining() {
        val s = state()
        val st = s.statements.single()
        s.addCardPayment(st, Money(30_000))
        val ps = s.paymentStatus(st)
        assertEquals(Money(70_000), ps.remaining)
        assertTrue(ps.minimumCovered)
    }

    @Test
    fun cardCycleOverrideMovesUpcomingCutoffAndDue() {
        val s = state()
        val st = s.latest.single()
        // Ekstre: kesim 10 Kasım, son ödeme 4 Aralık → sonraki dönem ekstrenin günleriyle
        val before = paymentEvents(s, LocalDate(2026, 12, 1), LocalDate(2027, 1, 31))
        assertTrue(before.any { it.kind == PayEvent.Kind.CUTOFF && it.date == LocalDate(2026, 12, 10) })
        s.setCardCycle(st, CardCycle(20, 1))
        val after = paymentEvents(s, LocalDate(2026, 12, 1), LocalDate(2027, 1, 31))
        assertTrue(after.any { it.kind == PayEvent.Kind.CUTOFF && it.date == LocalDate(2026, 12, 20) })
        assertTrue(after.none { it.kind == PayEvent.Kind.CUTOFF && it.date == LocalDate(2026, 12, 10) })
        // 1 Ocak 2027 Cuma resmî tatil (Yılbaşı): son ödeme ilk iş günü olan 4 Ocak Pazartesi'ye kayar
        assertTrue(after.any { it.kind == PayEvent.Kind.CARD && it.date == LocalDate(2027, 1, 4) })
        assertEquals(LocalDate(2026, 12, 4), s.nextDue(st))
        s.notice!!.action!!.invoke()
        assertTrue(s.data.cardCycles.isEmpty())
    }

    @Test
    fun subscriptionAndBillDatesCanBeMoved() {
        val s = state()
        val sub = Subscription("s", "Netflix", Money(22_999), renewalAnchor = LocalDate(2026, 10, 5))
        s.saveSubscription(sub)
        s.moveSubscription(sub, LocalDate(2026, 12, 5), LocalDate(2026, 12, 12))
        assertEquals(LocalDate(2026, 12, 12), s.data.subscriptions.single().nextRenewal(today))
        val events = paymentEvents(s, LocalDate(2027, 1, 1), LocalDate(2027, 1, 31)).filter { it.kind == PayEvent.Kind.SUBSCRIPTION }
        assertEquals(listOf(LocalDate(2027, 1, 12)), events.map { it.date })
        val bill = Bill("b", "Elektrik", BillType.ELECTRICITY, Money(85_000), LocalDate(2026, 12, 1), LocalDate(2026, 12, 15))
        s.saveBill(bill)
        s.moveBillDue(bill, LocalDate(2026, 12, 18))
        assertEquals(LocalDate(2026, 12, 18), s.data.bills.single().dueDate)
    }

    @Test
    fun goalsReduceLeftToSpendAndTrackDeposits() {
        val s = state()
        s.saveIncome(Income("i", "Maaş", Money(50_000_00), 15))
        val before = s.monthPlan().leftToSpend
        val g = PurchaseGoal("g", "Koltuk", Money(30_000_00), GoalCategory.FURNITURE, targetDate = LocalDate(2027, 6, 30), createdAt = today)
        s.saveGoal(g)
        assertEquals(Money(5_000_00), s.monthPlan().goals)
        assertEquals(before - Money(5_000_00), s.monthPlan().leftToSpend)
        s.depositToGoal(s.data.goals.single(), Money(5_000_00))
        assertEquals(Money(5_000_00), s.data.goals.single().saved)
        // Bu ayın payı ayrıldı: plan değişmez, çift sayılmaz
        assertEquals(Money(5_000_00), s.monthPlan().goals)
        s.markGoalBought(s.data.goals.single(), Money(28_000_00))
        assertEquals(GoalStatus.BOUGHT, s.data.goals.single().status)
        assertEquals(Money(5_000_00), s.monthPlan().goals) // bu ay ayrılan para yine bu ayın gideri
        assertEquals(Money.ZERO, s.monthPlan(LocalDate(2027, 2, 1)).goals)
    }

    @Test
    fun paletteCreatesGoalFromQuickText() {
        val s = state()
        paletteActions(s, "koltuk takımı 45.000 haziran").first { it.title.startsWith("Satın alma hedefi") }.run()
        val g = s.data.goals.single()
        assertEquals(GoalCategory.FURNITURE, g.category)
        assertEquals(LocalDate(2027, 6, 30), g.targetDate)
        assertEquals(Screen.GOALS, s.screen)
    }
}
