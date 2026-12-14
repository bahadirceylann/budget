package erp.app

import erp.core.budget.Bill
import erp.core.budget.BillType
import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.budget.cardKey
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ayarlar › Veriler › Verileri sil: seçilen gruplar silinir, diğerleri kalır, "Geri al" hepsini getirir. */
class DeleteDataTest {
    private val today = LocalDate(2026, 12, 3)
    private fun statement(cut: LocalDate) = CardStatement(
        Bank.GARANTI, "1234", cut, cut.plus(kotlinx.datetime.DatePeriod(days = 10)), Money(10_000), Money(2_000), Money(0), transactions = emptyList(),
    )
    private val sub = Subscription("s1", "Müzik", Money(9_999), renewalAnchor = LocalDate(2026, 1, 5))
    private val bill = Bill("b1", "Elektrik", BillType.entries.first(), Money(50_000), LocalDate(2026, 11, 1), LocalDate(2026, 11, 20))

    private fun setup(): Pair<AppState, () -> UserData> {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, UserData(subscriptions = listOf(sub), bills = listOf(bill)), persist = store::saveUserData, store = store, prefs = store)
        s.add(statement(LocalDate(2026, 10, 11)))
        s.add(statement(LocalDate(2026, 11, 11)))
        s.addLiveTransactions("GARANTI-1234", listOf(StatementTransaction(LocalDate(2026, 11, 20), "KAFE", Money(5_000), TxType.PURCHASE)))
        s.setCardLabel(s.latestAll.single(), "Bonus")
        return s to { PayloadStore({ disk }, {}, { "x" }).userData }
    }

    @Test fun onlySelectedGroupsAreDeleted() {
        val (s, saved) = setup()
        s.deleteData(setOf(DataPart.SUBSCRIPTIONS, DataPart.LIVE))
        assertTrue(s.data.subscriptions.isEmpty())
        assertEquals(listOf(bill), s.data.bills)
        assertEquals(listOf(bill), saved().bills)
        assertNull(s.liveStatement("GARANTI-1234"))
        assertEquals(2, s.statements.size)
        assertEquals("Bonus", s.cardLabels["GARANTI-1234"])
    }

    @Test fun undoBringsEverythingBack() {
        val (s, saved) = setup()
        s.deleteData(DataPart.entries.toSet())
        assertTrue(s.statements.isEmpty())
        assertTrue(s.data.subscriptions.isEmpty() && s.data.bills.isEmpty())
        assertTrue(s.cardLabels.isEmpty())
        assertEquals("Tüm veriler silindi", s.notice?.text)

        s.notice!!.action!!()
        assertEquals(listOf(sub), s.data.subscriptions)
        assertEquals(listOf(bill), saved().bills)
        assertEquals(1, s.liveStatement("GARANTI-1234")!!.transactions.size)
        assertEquals("Bonus", s.cardLabels["GARANTI-1234"])
    }

    @Test fun singleStatementCanBeDeleted() {
        val (s, _) = setup()
        val old = s.statements.first { it.liveOf == null && it.statementDate == LocalDate(2026, 10, 11) }
        s.deleteData(emptySet(), setOf(old.id()))
        assertEquals(listOf(LocalDate(2026, 11, 11)), s.statements.filter { it.liveOf == null }.map { it.statementDate })
        assertEquals("1 ekstre silindi", s.notice?.text)
        assertEquals(listOf(sub), s.data.subscriptions)
        assertEquals("GARANTI-1234", s.latestAll.single().cardKey())
    }
}
