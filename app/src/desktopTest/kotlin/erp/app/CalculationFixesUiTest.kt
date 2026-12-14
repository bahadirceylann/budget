package erp.app

import erp.app.screens.activeInstallments
import erp.app.screens.renewalAnchorFor
import erp.app.ui.parseMoneyInput
import erp.app.ui.parseQuantityInput
import erp.app.ui.parseSignedMoneyInput
import erp.core.budget.Cycle
import erp.core.budget.Subscription
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.*

/** İnceleme raporundaki arayüz tarafı hataların regresyon testleri (2.3, 2.4, 2.8, 2.9, 2.12, 2.15). */
class CalculationFixesUiTest {
    private val today = LocalDate(2026, 12, 3)
    private fun statement(bank: Bank, last4: String, cut: LocalDate) =
        CardStatement(bank, last4, cut, cut.plus(kotlinx.datetime.DatePeriod(days = 10)), Money(10_000), Money(2_000), Money(0), transactions = emptyList())

    // 2.3
    @Test fun editingASubscriptionKeepsItsAnchor() {
        val s = Subscription("s1", "Müzik", Money(5_999), renewalAnchor = LocalDate(2026, 1, 15))
        val next = s.nextRenewal(today)
        assertEquals(LocalDate(2026, 12, 15), next)
        assertEquals(s.renewalAnchor, renewalAnchorFor(s, next, Cycle.MONTHLY, today), "yalnızca ad değişince başlangıç kaymamalı")
        val moved = renewalAnchorFor(s, LocalDate(2026, 12, 20), Cycle.MONTHLY, today)
        assertEquals(LocalDate(2026, 12, 20), s.copy(renewalAnchor = moved).nextRenewal(today))
        assertEquals(LocalDate(2026, 12, 20), renewalAnchorFor(s, LocalDate(2026, 12, 20), Cycle.YEARLY, today))
        assertEquals(LocalDate(2026, 12, 20), renewalAnchorFor(null, LocalDate(2026, 12, 20), Cycle.MONTHLY, today))
    }

    // 2.4
    @Test fun csvOrLiveImportDoesNotMakeRealCardsStale() {
        val s = AppState(today)
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 10, 1)))
        s.add(statement(Bank.OTHER, "0000", today)) // bugünkü CSV dökümü
        assertTrue(s.isCardActive("GARANTI-1234"))
        assertEquals(1, s.latest.size)
    }

    // 2.8
    @Test fun oneRefundCancelsOnlyOneOfTwoIdenticalInstallments() {
        val inst = Installment(2, 6, Money(600_00))
        val buy = StatementTransaction(today, "TELEFON", Money(100_00), TxType.PURCHASE, inst)
        val refund = StatementTransaction(today, "TELEFON", Money(-100_00), TxType.REFUND, inst)
        val r = activeInstallments(listOf(buy, buy, refund))
        assertEquals(1, r.active.size)
        assertEquals(1, r.cancelled)
    }

    // 2.9
    @Test fun quantityParsing() {
        assertEquals(1.5, parseQuantityInput("1.5"))
        assertEquals(1.5, parseQuantityInput("1,5"))
        assertEquals(1234.5, parseQuantityInput("1.234,5"))
        assertEquals(1234.5, parseQuantityInput("1,234.5"))
        assertEquals(1_000_000.0, parseQuantityInput("1.000.000"))
        assertEquals(12.0, parseQuantityInput(" 12 "))
        assertNull(parseQuantityInput("0"))
        assertNull(parseQuantityInput("abc"))
    }

    // 2.12
    @Test fun changingCardStateRefreshesCachedTotals() {
        val s = AppState(today)
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 11, 11)))
        val before = s.statementRevision
        s.setCardActive("GARANTI-1234", false)
        assertTrue(s.statementRevision > before)
    }

    // 2.15
    @Test fun negativeAmountTakesMoneyBackFromAGoal() {
        assertEquals(-parseMoneyInput("500")!!, parseSignedMoneyInput("-500"))
        assertEquals(parseMoneyInput("500"), parseSignedMoneyInput("500"))
        val s = AppState(today)
        val g = erp.core.budget.PurchaseGoal("g", "Koltuk", Money(10_000_00), createdAt = today)
        s.saveGoal(g)
        s.depositToGoal(s.data.goals.single(), Money(2_000_00))
        s.depositToGoal(s.data.goals.single(), -Money(500_00))
        assertEquals(Money(1_500_00), s.data.goals.single().saved)
        s.depositToGoal(s.data.goals.single(), -Money(5_000_00)) // birikimden fazlası geri alınamaz
        assertEquals(Money(1_500_00), s.data.goals.single().saved)
    }
}
