package erp.app

import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssetsStateTest {
    private val today = LocalDate(2026, 12, 4)
    private val account = BankAccount("acc", "Maaş", balance = Money(1_000_000), updatedAt = LocalDate(2026, 11, 1))

    @Test fun cardPaymentFromAccountReducesBalanceAndClearingGivesItBack() {
        val s = AppState(today, UserData(accounts = listOf(account)))
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 11, 20), LocalDate(2026, 11, 30), Money(300_000), Money(30_000), Money(0), transactions = emptyList())
        s.add(st)
        s.addCardPayment(st, Money(300_000), "acc")
        assertEquals(Money(700_000), s.data.accounts.single().balance)
        assertEquals(today, s.data.accounts.single().updatedAt)
        s.clearCardPayments(st)
        assertEquals(Money(1_000_000), s.data.accounts.single().balance)
    }

    @Test fun cardPaymentFromAccountDoesNotLowerNetWorthTwice() {
        val s = AppState(today, UserData(accounts = listOf(account)))
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 11, 20), LocalDate(2026, 11, 30), Money(300_000), Money(30_000), Money(0), transactions = emptyList())
        s.add(st)
        assertEquals(Money(700_000), s.netWorth().net)
        s.addCardPayment(st, Money(100_000), "acc")
        assertEquals(Money(200_000), s.netWorth().cardDebt)
        assertEquals(Money(700_000), s.netWorth().net)
        s.addCardPayment(st, Money(200_000), "acc")
        assertEquals(Money.ZERO, s.netWorth().cardDebt)
        assertEquals(Money(700_000), s.netWorth().net)
    }

    @Test fun sellingSendsMoneyToCashAndGoal() {
        val goal = PurchaseGoal("g", "Yeni telefon", Money(5_000_000), createdAt = today)
        val item = SaleItem("i", "Eski telefon", Money(2_000_000), goalId = "g", addedAt = today)
        val s = AppState(today, UserData(goals = listOf(goal), sales = listOf(item)))
        s.sell(item, Money(1_800_000), null, toCash = true)
        assertEquals(SaleStatus.SOLD, s.data.sales.single().status)
        assertEquals(Money(1_800_000), AssetPlanner.cashBalance(s.data))
        assertEquals(Money(1_800_000), s.data.goals.single().saved)
        // Geri al: satış, nakit ve hedef birikimi birlikte geri döner
        s.notice!!.action!!()
        assertEquals(SaleStatus.TO_LIST, s.data.sales.single().status)
        assertTrue(s.data.cash.isEmpty())
        assertEquals(Money.ZERO, s.data.goals.single().saved)
    }

    @Test fun shoppingLineIsParsedAndFinishingRecordsCash() {
        val s = AppState(today)
        s.addShopping("süt 2 lt 45")
        s.addShopping("ekmek")
        val milk = s.data.shopping.first()
        assertEquals("Süt", milk.name)
        assertEquals("2 lt", milk.quantity)
        assertEquals(Money(4_500), milk.price)
        assertEquals(null, s.data.shopping[1].price)
        s.toggleShopping(milk)
        s.finishShopping(Money(4_800))
        assertEquals(listOf("Ekmek"), s.data.shopping.map { it.name })
        val e = s.data.cash.single()
        assertEquals(CashKind.SPEND, e.kind)
        assertEquals(SpendCategory.MARKET, e.category)
        assertEquals(1, s.data.shoppingHistory["süt"])
    }

    @Test fun countingCashRecordsTheDifference() {
        val s = AppState(today)
        s.addCash(CashEntry("x", today, CashKind.IN, Money(50_000)))
        s.countCash(Money(42_000))
        assertEquals(Money(42_000), AssetPlanner.cashBalance(s.data))
    }
}
