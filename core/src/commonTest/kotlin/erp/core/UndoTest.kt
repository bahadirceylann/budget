package erp.core

import erp.core.budget.*
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class UndoTest {
    private fun sub(id: String, name: String) = Subscription(id, name, Money(100), renewalAnchor = LocalDate(2026, 1, 1))

    @Test
    fun undoingFirstChangeKeepsSecond() {
        val d0 = UserData(subscriptions = listOf(sub("a", "A"), sub("b", "B")))
        val d1 = d0.copy(subscriptions = d0.subscriptions.filterNot { it.id == "a" })   // A silindi
        val d2 = d1.copy(subscriptions = d1.subscriptions.map { it.copy(name = "B2") }, budgets = mapOf(SpendCategory.FOOD to Money(5)))
        val undone = Undo.revert(d0, d1, d2)
        assertEquals(listOf("A", "B2"), undone.subscriptions.map { it.name })
        assertEquals(mapOf(SpendCategory.FOOD to Money(5)), undone.budgets)
    }

    @Test
    fun undoAddAndMapChange() {
        val d0 = UserData()
        val d1 = d0.copy(incomes = listOf(Income("i", "Maaş", Money(1))), categoryRules = mapOf("X" to SpendCategory.FOOD))
        val d2 = d1.copy(people = listOf(Person("p", "Ali")))
        val undone = Undo.revert(d0, d1, d2)
        assertEquals(emptyList(), undone.incomes)
        assertEquals(emptyMap(), undone.categoryRules)
        assertEquals(1, undone.people.size)
    }
}
