package erp.app

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import erp.app.screens.parseRate
import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Denetim raporlarının Faz 1 maddeleri: uygulama durumu tarafı. */
class AuditPhase1UiTest {
    private val today = LocalDate(2026, 12, 8)
    private fun st(bank: Bank = Bank.GARANTI, last4: String = "1234", liveOf: String? = null, txs: List<StatementTransaction> = emptyList()) =
        CardStatement(bank, last4, LocalDate(2026, 11, 20), LocalDate(2026, 11, 30), Money(300_000), Money(30_000), Money(0),
            transactions = txs, liveOf = liveOf)

    // ---- Antigravity 1.6: TL tutar döviz / altın hesabına kur çevrimsiz yazılmasın
    @Test fun cardPaymentFromForeignAccountDoesNotTouchItsBalance() {
        val usd = BankAccount("usd", "Dolar", currency = Currency.USD, balance = Money(100_000), updatedAt = today)
        val s = AppState(today, UserData(accounts = listOf(usd)))
        val card = st().also(s::add)
        s.addCardPayment(card, Money(50_000), "usd")
        assertEquals(Money(100_000), s.data.accounts.single().balance)
        assertNull(s.data.cardPayments.single().accountId)
        s.clearCardPayments(card)
        assertEquals(Money(100_000), s.data.accounts.single().balance)
    }

    @Test fun sellingTwiceAddsTheMoneyOnce() {
        val acc = BankAccount("acc", "Maaş", balance = Money(0), updatedAt = today)
        val item = SaleItem("i", "Eski telefon", Money(2_000_000), addedAt = today)
        val s = AppState(today, UserData(accounts = listOf(acc), sales = listOf(item)))
        s.sell(item, Money(1_000_000), "acc", toCash = false)
        s.sell(item, Money(1_000_000), "acc", toCash = false)
        assertEquals(Money(1_000_000), s.data.accounts.single().balance)
    }

    // ---- Savant S4 / Antigravity 5.8: kart silinince bağlı kayıtlar da gider, geri al hepsini getirir
    @Test fun deletingACardRemovesItsLiveRowsNotesAndPayments() {
        val tx = StatementTransaction(LocalDate(2026, 11, 10), "MARKET", Money(10_000), TxType.PURCHASE)
        val other = CardPayment("p2", "ISBANK-9999", LocalDate(2026, 11, 20), Money(1), today)
        val s = AppState(today, UserData(
            txNotes = mapOf(txKey("GARANTI-1234", tx) to TxNote("not"), txKey("ISBANK-9999", tx) to TxNote("kalsın")),
            cardPayments = listOf(CardPayment("p1", "GARANTI-1234", LocalDate(2026, 11, 20), Money(1_000), today), other),
            cardCycles = mapOf("GARANTI-1234" to CardCycle(20, 30)),
        ))
        s.add(st(txs = listOf(tx)))
        s.add(st(bank = Bank.OTHER, liveOf = "GARANTI-1234", txs = listOf(tx)))
        s.add(st(bank = Bank.ISBANK, last4 = "9999"))

        s.deleteCard("GARANTI-1234")
        assertEquals(listOf("ISBANK-9999"), s.statements.map { it.cardKey() })
        assertEquals(setOf(txKey("ISBANK-9999", tx)), s.data.txNotes.keys)
        assertEquals(listOf(other), s.data.cardPayments)
        assertTrue(s.data.cardCycles.isEmpty())

        s.notice!!.action!!()
        assertEquals(2, s.data.txNotes.size)
        assertEquals(2, s.data.cardPayments.size)
        assertEquals(CardCycle(20, 30), s.data.cardCycles["GARANTI-1234"])
    }

    // ---- Antigravity 4.1 / Savant M2: bağlanmamış dosya işlemleri gösterilmez
    @Test fun paletteHidesFileActionsWhenPlatformHasNone() {
        val s = AppState(today)
        val all = paletteActions(s, "").map { it.title }
        assertTrue(all.any { "CSV" in it })
        s.fileImport = false; s.fileExport = false
        assertFalse(paletteActions(s, "").any { "CSV" in it.title })
    }

    // ---- Antigravity 3.2: kur metni
    @Test fun rateParsing() {
        assertEquals(43.55, parseRate("43,55"))
        assertEquals(3150.25, parseRate("3.150,25"))
        assertEquals(43.55, parseRate("43.55"))
        assertEquals(43.0, parseRate("43,"))
        assertNull(parseRate(""))
        assertNull(parseRate("abc"))
        assertNull(parseRate("0"))
    }

    // ---- Antigravity 3.4: Esc bildirim panelini kapatır
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun escapeClosesNotificationsPanel() {
        val s = AppState(today)
        s.dialog = Dialog.Notifications
        assertTrue(handleShortcut(s, KeyEvent(key = Key.Escape, type = KeyEventType.KeyDown)))
        assertNull(s.dialog)
    }
}
