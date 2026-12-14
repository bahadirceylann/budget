package erp.app

import erp.app.screens.guessCard
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScreenshotCardGuessTest {
    private val known = listOf("GARANTI-8022", "ISBANK-1111", "ISBANK-2222")

    @Test fun eachBankGetsItsOwnCard() {
        assertEquals("GARANTI-8022", guessCard(Bank.GARANTI, null, known, known))
        assertEquals("ISBANK-2222", guessCard(Bank.ISBANK, "2222", known, known))
        // İki İş Bankası kartı varken numara görünmüyorsa kullanıcı seçer
        assertNull(guessCard(Bank.ISBANK, null, known, known))
        // Kartı olmayan banka için yeni kart önerilir
        assertEquals("ENPARA-3333", guessCard(Bank.ENPARA, "3333", known, known + "ENPARA-3333"))
    }

    @Test fun severalCardsAreAddedTogetherAndUndoneTogether() {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(LocalDate(2026, 12, 3), store = store, prefs = store)
        val tx = { d: String -> StatementTransaction(LocalDate(2026, 11, 25), d, Money(1_000), TxType.PURCHASE) }
        s.addLiveTransactions(mapOf("GARANTI-8022" to listOf(tx("A")), "ISBANK-1111" to listOf(tx("B"), tx("C"))))
        assertEquals(1, s.liveStatement("GARANTI-8022")!!.transactions.size)
        assertEquals(2, s.liveStatement("ISBANK-1111")!!.transactions.size)
        assertEquals("3 hareket eklendi · 2 kart", s.notice?.text)
        s.notice!!.action!!()
        assertNull(s.liveStatement("GARANTI-8022"))
        assertNull(s.liveStatement("ISBANK-1111"))
    }
}
