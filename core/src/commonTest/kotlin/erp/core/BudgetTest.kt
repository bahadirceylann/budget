package erp.core

import erp.core.budget.*
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class BudgetTest {
    private val d = LocalDate(2026, 11, 1)

    @Test fun equalSplitDistributesKurus() {
        val shares = Splitter.split(Money(10000), SplitMode.EQUAL, listOf(Participant(ME), Participant("ali"), Participant("ayse")))
        assertEquals(listOf(3334L, 3333L, 3333L), shares.values.map { it.minor })
    }

    @Test fun percentSplitAddsUpExactly() {
        val shares = Splitter.split(Money(53205), SplitMode.PERCENT, listOf(Participant(ME, 5000), Participant("ali", 3000), Participant("ayse", 2000)))
        assertEquals(53205L, shares.values.sumOf { it.minor })
        assertEquals(10641L, shares["ayse"]!!.minor)
    }

    @Test fun amountSplitPutsDifferenceOnFirst() {
        val shares = Splitter.split(Money(10000), SplitMode.AMOUNT, listOf(Participant(ME, 6000), Participant("ali", 3000)))
        assertEquals(7000L, shares[ME]!!.minor)
    }

    @Test fun ledgerBalances() {
        val bills = listOf(
            Bill("1", "Doğalgaz", BillType.GAS, Money(90000), d, d, d, paidBy = ME,
                participants = listOf(Participant(ME), Participant("ali"), Participant("ayse"))),
            Bill("2", "İnternet", BillType.INTERNET, Money(40000), d, d, d, paidBy = "ali",
                participants = listOf(Participant(ME), Participant("ali"))),
            Bill("3", "Su", BillType.WATER, Money(10000), d, d, paidBy = null,
                participants = listOf(Participant(ME), Participant("ali"))),
        )
        val bal = Ledger.balances(bills, listOf(Settlement("s", "ayse", ME, Money(10000), d)))
        assertEquals(10000L, bal["ali"]!!.minor)   // bana 300 borçlu, ben ona 200 borçluyum
        assertEquals(20000L, bal["ayse"]!!.minor)  // 300 borçlu, 100 ödedi
    }

    @Test fun renewalDoesNotDrift() {
        val s = Subscription("x", "Netflix", Money(22999), renewalAnchor = LocalDate(2026, 1, 31))
        assertEquals(LocalDate(2026, 12, 31), s.nextRenewal(LocalDate(2026, 12, 3)))
        assertEquals(LocalDate(2026, 2, 28), s.nextRenewal(LocalDate(2026, 2, 1)))
        assertEquals(10000L, s.copy(cycle = Cycle.YEARLY, amount = Money(120000)).monthlyAmount.minor)
    }

    @Test fun priceHistory() {
        val s = Subscription("x", "Spotify", Money(5999), renewalAnchor = d).withPrice(Money(9999), LocalDate(2026, 12, 1))
        assertEquals(2, s.priceHistory.size)
        assertEquals(66, s.priceChangePercent!!.toInt())
    }

    @Test fun userDataRoundTrip() {
        val data = UserData(people = listOf(Person("ali", "Ali")), fxRates = mapOf(Currency.USD to 43.2),
            subscriptions = listOf(Subscription("x", "Claude", Money(2000), Currency.USD, renewalAnchor = d)))
        assertEquals(data, UserData.decode(data.encode()))
    }
}
