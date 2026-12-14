package erp.core

import erp.core.budget.*
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AssetsTest {
    private val today = LocalDate(2026, 12, 4)
    private val fx = { m: Money, c: Currency -> when (c) { Currency.TRY -> m; Currency.USD -> Money(m.minor * 40); else -> null } }

    @Test fun netWorthAddsAssetsAndSubtractsCardDebt() {
        val d = UserData(
            accounts = listOf(
                BankAccount("a", "Maaş", kind = AccountKind.CHECKING, balance = Money(1_000_000), updatedAt = today),
                BankAccount("b", "Dolar", kind = AccountKind.SAVINGS, currency = Currency.USD, balance = Money(10_000), updatedAt = today),
                BankAccount("c", "Altın", kind = AccountKind.SAVINGS, currency = Currency.XAU, balance = Money(500), updatedAt = today),
            ),
            holdings = listOf(Holding("h", "Fon", HoldingKind.FUND, 10.0, Money(100_000), Money(12_000), today)),
            cash = listOf(CashEntry("1", today, CashKind.ADJUST, Money(50_000)), CashEntry("2", today, CashKind.SPEND, Money(8_500))),
            sales = listOf(SaleItem("s", "Telefon", Money(2_000_000), addedAt = today), SaleItem("t", "Eski", Money(1), status = SaleStatus.SOLD, addedAt = today)),
        )
        val nw = AssetPlanner.netWorth(d, Money(300_000), fx)
        assertEquals(Money(1_000_000 + 400_000), nw.accounts)
        assertEquals(setOf(Currency.XAU), nw.missingRates)
        assertEquals(Money(120_000), nw.investments)
        assertEquals(Money(41_500), nw.cash)
        assertEquals(Money(2_000_000), nw.forSale)
        assertEquals(Money(1_400_000 + 120_000 + 41_500 + 2_000_000 - 300_000), nw.net)
        assertEquals(Money(20_000), d.holdings.single().profit)
    }

    @Test fun historyKeepsOneSnapshotPerMonth() {
        val nw = AssetPlanner.netWorth(UserData(), Money(5), fx)
        val h1 = AssetPlanner.record(emptyList(), today, nw)
        val h2 = AssetPlanner.record(h1, LocalDate(2026, 12, 20), nw.copy(cash = Money(100)))
        assertEquals(listOf("2026-12"), h2.map { it.month })
        assertEquals(Money(100), h2.single().assets)
        assertNull(AssetPlanner.monthsCovered(nw, Money.ZERO))
    }

    @Test fun cashSpendingCountsInTheMonthlyBudget() {
        val d = UserData(cash = listOf(CashEntry("1", today, CashKind.SPEND, Money(8_500), "Kahve", SpendCategory.FOOD)))
        val plan = BudgetPlanner.plan(today, d, emptyList(), emptyList()) { m, _ -> m }
        assertEquals(Money(8_500), plan.spentByCategory[SpendCategory.FOOD])
        assertEquals(Money(8_500), plan.flexibleSpent)
    }
}
