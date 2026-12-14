package erp.core

import erp.core.budget.*
import erp.core.io.CsvImport
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Denetim raporu 6.5: serbest harcamanın (bütçeden düşen kısım) uçtan uca senaryoları. Gerçek kullanımdaki gibi
 * kart ekstresi + hesap dökümü (CSV) birlikte; sabit giderler (abonelik, fatura, taksit) iki kez sayılmamalı,
 * para girişleri harcamayı azaltmamalı.
 */
class PlanScenariosTest {
    private val today = LocalDate(2026, 12, 20)
    private fun tx(desc: String, amount: Long, day: Int = 5, type: TxType = TxType.PURCHASE) =
        StatementTransaction(LocalDate(2026, 12, day), desc, Money(amount), type)

    private fun card(vararg txs: StatementTransaction) =
        CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 12, 15), LocalDate(2026, 12, 25), Money(0), Money(0), Money(0), transactions = txs.toList())

    private fun plan(data: UserData, vararg sts: CardStatement) =
        BudgetPlanner.plan(today, data, sts.toList(), sts.toList()) { m, _ -> m }

    private val salary = listOf(Income("i", "Maaş", Money(5_000_000), 1))

    @Test
    fun salaryInAccountExportDoesNotReduceSpending() {
        val account = CsvImport.preview(
            "Tarih;Açıklama;Tutar\n03.12.2026;MAAS;50.000,00\n04.12.2026;MIGROS;-400,00\n05.12.2026;A101;-100,00\n",
            "Vadesiz", "",
        ).statement
        assertEquals(Money(50_000), plan(UserData(incomes = salary), account).flexibleSpent)
    }

    @Test
    fun refundOfAPurchaseReducesSpending() {
        val st = card(tx("ZARA ISTANBUL", 100_000), tx("IADE ZARA ISTANBUL", -40_000, day = 8, type = TxType.REFUND), tx("MIGROS", 20_000))
        assertEquals(Money(80_000), plan(UserData(incomes = salary), st).flexibleSpent)
    }

    @Test
    fun registeredBillIsNotCountedTwiceButOtherUtilitiesAre() {
        val st = card(tx("ENERJISA ELEKTRIK FATURA", 85_000), tx("ASKI SU FATURASI", 30_000), tx("MIGROS", 20_000))
        val bills = listOf(Bill("b", "Elektrik", BillType.ELECTRICITY, Money(85_000), LocalDate(2026, 12, 1), LocalDate(2026, 12, 10)))
        // Elektrik faturası sabit giderde; kaydı olmayan su faturası ve market bütçeden düşer
        assertEquals(Money(50_000), plan(UserData(incomes = salary, bills = bills), st).flexibleSpent)
    }

    @Test
    fun subscriptionChargedOnCardIsFixedNotFlexible() {
        val st = card(tx("SPOTIFY P1234", 5_999), tx("STEAM GAMES", 30_000))
        val subs = listOf(Subscription("s", "Spotify", Money(5_999), renewalAnchor = LocalDate(2026, 11, 5)))
        val p = plan(UserData(incomes = salary, subscriptions = subs), st)
        assertEquals(Money(30_000), p.flexibleSpent)
        assertEquals(Money(5_999), p.subscriptions)
    }

    @Test
    fun interestTaxAndFeesReduceTheRemainingBudgetButPaymentsDoNot() {
        // Faiz, vergi ve ücret gerçek nakit çıkışıdır (bilinçli tasarım); karta yapılan ödeme ise harcama değildir
        val st = card(tx("MIGROS", 20_000), tx("Faiz", 3_000, type = TxType.INTEREST), tx("KKDF", 450, type = TxType.TAX),
            tx("Yıllık kart ücreti", 50_000, type = TxType.FEE), tx("ODEME - TESEKKURLER", -100_000, type = TxType.PAYMENT))
        assertEquals(Money(73_450), plan(UserData(incomes = salary), st).flexibleSpent)
    }

    @Test
    fun sameTransactionInTwoOverlappingExportsCountsOnce() {
        val a = card(tx("MIGROS", 20_000, day = 3), tx("SHELL", 90_000, day = 4))
        val b = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 12, 18), LocalDate(2026, 12, 28), Money(0), Money(0), Money(0),
            transactions = listOf(tx("SHELL", 90_000, day = 4), tx("A101", 10_000, day = 16)))
        assertEquals(Money(120_000), plan(UserData(incomes = salary), a, b).flexibleSpent)
    }
}
