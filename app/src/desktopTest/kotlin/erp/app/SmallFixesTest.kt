package erp.app

import erp.app.screens.holdingCost
import erp.app.screens.parsePercentBasisPoints
import erp.core.analysis.Stats
import erp.core.budget.Holding
import erp.core.model.*
import erp.core.parse.LiveImport
import kotlinx.datetime.LocalDate
import kotlin.test.*

/** İkinci inceleme raporunun küçük maddeleri (2.9, 2.10, 2.11). */
class SmallFixesTest {
    private val d = LocalDate(2026, 12, 8)
    private fun tx(desc: String, minor: Long, date: LocalDate = d) = StatementTransaction(date, desc, Money(minor), TxType.PURCHASE)

    // 2.9
    @Test fun percentSplitsThatAddUpTo100AreAccepted() {
        assertEquals(10_000L, parsePercentBasisPoints("19,99")!! + parsePercentBasisPoints("80,01")!!)
        assertEquals(10_000L, parsePercentBasisPoints("57,1")!! + parsePercentBasisPoints("42,9")!!)
        assertEquals(3_333L, parsePercentBasisPoints(" 33,33 "))
        assertNull(parsePercentBasisPoints("-5"))
        assertNull(parsePercentBasisPoints("abc"))
    }

    @Test fun editingAHoldingWithoutChangesKeepsItsCost() {
        val h = Holding("h", "Fon", quantity = 3.0, cost = Money(1_000_00), price = Money(400_00), updatedAt = d)
        val shownUnit = Money(333_33) // 1.000 / 3, ekranda yuvarlanmış
        assertEquals(Money(1_000_00), holdingCost(h, 3.0, shownUnit, unitCostUntouched = true))
        assertEquals(Money(2_000_00), holdingCost(h, 6.0, shownUnit, unitCostUntouched = true), "miktar iki katına çıkınca maliyet de")
        assertEquals(Money(1_050_00), holdingCost(h, 3.0, Money(350_00), unitCostUntouched = false))
    }

    // 2.10
    @Test fun liveMatchingUsesTheWholeMerchantName() {
        assertFalse(LiveImport.same(tx("MIGROS", 100_00), tx("MIGROS2", 100_00)))
        assertTrue(LiveImport.same(tx("MIGROS SANAL MAGAZA", 100_00), tx("MIGROS SANAL", 100_00)), "kesilmiş açıklama aynı işlem")
        // Farklı görüntülerde tekrar edenler bir kez, aynı görüntüdeki iki eş iki kez
        val combined = LiveImport.combine(listOf(
            listOf(tx("KAHVE DUKKANI", 50_00), tx("KAHVE DUKKANI", 50_00), tx("MIGROS", 100_00)),
            listOf(tx("KAHVE DUKKANI", 50_00), tx("MIGROS2", 100_00)),
        ))
        assertEquals(listOf("KAHVE DUKKANI", "KAHVE DUKKANI", "MIGROS", "MIGROS2"), combined.map { it.description }.sorted())
        val plan = LiveImport.plan(listOf(tx("MIGROS2", 100_00)), null, existing = listOf(tx("MIGROS", 100_00)))
        assertEquals(LiveImport.Status.NEW, plan.single().status)
    }

    // 2.11
    @Test fun topMerchantIsTheLargestEvenIfItFell() {
        val nov = LocalDate(2026, 11, 5); val dec = LocalDate(2026, 12, 5)
        val st = CardStatement(Bank.GARANTI, "1", dec, dec, Money(0), Money(0), Money(0), transactions = listOf(
            tx("KIRA", 20_000_00, nov), tx("KIRA", 15_000_00, dec), tx("KAHVE", 100_00, nov), tx("KAHVE", 300_00, dec),
        ))
        assertEquals("KIRA", Stats.topMerchants(listOf(st), LocalDate(2026, 12, 1), limit = 1).single().first.uppercase())
    }
}
