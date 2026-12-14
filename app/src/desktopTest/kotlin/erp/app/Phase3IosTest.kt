package erp.app

import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Faz 3 · iOS: platformdan bağımsız kısımlar (hatırlatma listesi, kartsız hızlı harcama). */
class Phase3IosTest {
    private val today = LocalDate(2026, 12, 8)

    private fun withBill(due: LocalDate) = AppState(today, UserData(bills = listOf(
        Bill("b", "Elektrik", BillType.ELECTRICITY, Money(85_000), LocalDate(2026, 12, 1), due),
    )))

    @Test fun remindersTwoDaysBeforeAndOnTheDueDate() {
        val r = withBill(LocalDate(2026, 12, 20)).upcomingReminders()
        assertEquals(listOf(LocalDate(2026, 12, 18), LocalDate(2026, 12, 20)), r.map { it.date })
        assertTrue(r.first().text.contains("2 gün sonra") || r.first().text.contains("in 2 days"), r.first().text)
        assertEquals(r.size, r.map { it.id }.distinct().size)
    }

    @Test fun pastReminderDatesAreSkipped() {
        // Son ödeme yarın: "2 gün kala" dünde kaldı, yalnız son gün kalır
        assertEquals(listOf(LocalDate(2026, 12, 9)), withBill(LocalDate(2026, 12, 9)).upcomingReminders().map { it.date })
    }

    @Test fun remindersHideAmountsWhenPrivacyIsOn() {
        val s = withBill(LocalDate(2026, 12, 20))
        assertTrue(s.upcomingReminders().first().text.contains("850"))
        s.toggleAmounts()
        assertFalse(s.upcomingReminders().first().text.contains("850"))
    }

    @Test fun noRemindersWhenTurnedOff() {
        val s = withBill(LocalDate(2026, 12, 20))
        s.setRemindersEnabledValue(false)
        assertTrue(s.upcomingReminders().isEmpty())
    }

    // Antigravity 4.2: Kısayollar'dan harcama, hiç kart yokken nakit olarak kaydedilir
    @Test fun quickExpenseWithoutCardsBecomesCash() {
        val s = AppState(today)
        s.addQuickExpense(Money(12_000), "Simit", SpendCategory.FOOD)
        val e = s.data.cash.single()
        assertEquals(CashKind.SPEND, e.kind)
        assertEquals(Money(12_000), e.amount)
        assertEquals(SpendCategory.FOOD, e.category)
    }
}
