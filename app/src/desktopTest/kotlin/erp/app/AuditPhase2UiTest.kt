package erp.app

import erp.app.screens.activeInstallments
import erp.app.ui.parseMoneyInput
import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Denetim raporlarının Faz 2 maddeleri: uygulama durumu tarafı. */
class AuditPhase2UiTest {
    private val today = LocalDate(2026, 12, 8)

    // ---- Antigravity 1.14: sıfır / eksi limit kaldırılır
    @Test fun negativeOrZeroBudgetRemovesTheLimit() {
        val s = AppState(today)
        s.setBudget(SpendCategory.MARKET, Money(500_000))
        assertEquals(Money(500_000), s.data.budgets[SpendCategory.MARKET])
        s.setBudget(SpendCategory.MARKET, Money(-100))
        assertNull(s.data.budgets[SpendCategory.MARKET])
    }

    @Test fun moneyInputRejectsMalformedGrouping() {
        assertNull(parseMoneyInput("1.234.56"))
        assertEquals(Money(123_456), parseMoneyInput("1.234,56"))
    }

    // ---- Antigravity 3.9: kişi silme yalnız kullanılmıyorsa
    @Test fun personIsDeletedOnlyWhenUnused() {
        val used = Person("p1", "Ali"); val free = Person("p2", "Ayşe")
        val bill = Bill("b", "Elektrik", BillType.ELECTRICITY, Money(10_000), today, today, participants = listOf(Participant(ME), Participant("p1")))
        val s = AppState(today, UserData(people = listOf(used, free), bills = listOf(bill)))
        assertFalse(s.deletePerson("p1"))
        assertTrue(s.deletePerson("p2"))
        assertEquals(listOf(used), s.data.people)
    }

    // ---- Savant F6: kısaltılmış açıklamalı taksit iadesi
    @Test fun shortenedRefundCancelsTheInstallment() {
        val inst = Installment(1, 3, Money(300_000))
        val buy = StatementTransaction(today, "TEKNOSA ISTANBUL AVM", Money(100_000), TxType.PURCHASE, installment = inst)
        val refund = StatementTransaction(today, "TEKNOSA IST", Money(-100_000), TxType.REFUND, installment = inst)
        val other = StatementTransaction(today, "MEDIAMARKT", Money(100_000), TxType.PURCHASE, installment = inst)
        val r = activeInstallments(listOf(buy, refund, other))
        assertEquals(listOf(other), r.active)
        assertEquals(1, r.cancelled)
    }

    // ---- Antigravity 3.10: veri silme sayımı artıkları da gösterir
    @Test fun deleteDataCountsLeftovers() {
        val s = AppState(today, UserData(dismissedSuggestions = setOf("x")))
        assertEquals(1, s.count(DataPart.SUBSCRIPTIONS))
    }

    // ---- Savant U6: sondaki sayı miktar mı fiyat mı
    @Test fun shoppingQuickEntryTellsQuantityFromPrice() {
        assertEquals(Triple("Yumurta", "10", null), parseShopping("yumurta 10"))
        assertEquals(Triple("Yumurta", "", Money(1_000)), parseShopping("yumurta 10 TL"))
        assertEquals(Triple("Süt", "2 lt", Money(4_500)), parseShopping("süt 2 lt 45"))
        assertEquals(Triple("Deterjan", "", Money(18_000)), parseShopping("deterjan 180"))
        assertEquals(Triple("Ekmek", "", Money(1_250)), parseShopping("ekmek 12,50"))
        assertEquals(Triple("Ekmek", "", null), parseShopping("ekmek"))
        assertNull(parseShopping("  "))
    }
}
