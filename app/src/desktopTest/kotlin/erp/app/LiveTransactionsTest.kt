package erp.app

import erp.core.budget.cardKey
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ekran görüntüsünden eklenen güncel hareketler: saklanır, borca girmez, ekstre gelince düşülür. */
class LiveTransactionsTest {
    private val today = LocalDate(2026, 12, 3)
    private fun statement(cut: LocalDate, vararg txs: StatementTransaction) = CardStatement(
        Bank.GARANTI, "1234", cut, cut.plus(kotlinx.datetime.DatePeriod(days = 10)), Money(10_000), Money(2_000), Money(0),
        transactions = txs.toList(),
    )
    private fun tx(d: LocalDate, desc: String, minor: Long) = StatementTransaction(d, desc, Money(minor), TxType.PURCHASE)

    @Test fun liveTransactionsAreStoredAndReplacedByTheNextStatement() {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, store = store, prefs = store)
        s.add(statement(LocalDate(2026, 11, 11)))
        val key = "GARANTI-1234"
        assertEquals(LocalDate(2026, 11, 11), s.lastCutoff(key))

        s.addLiveTransactions(key, listOf(tx(LocalDate(2026, 11, 20), "KAFE", 5_000), tx(LocalDate(2026, 12, 2), "MARKET", 20_000)))
        val live = s.liveStatement(key)!!
        assertEquals(Bank.OTHER, live.bank)
        assertEquals(2, live.transactions.size)
        // Borç hesabı yalnızca gerçek ekstreye bakar
        assertEquals(listOf(Bank.GARANTI), s.latestAll.map { it.bank })

        // Yeni ekstre 11 Aralık'ta kesildi: 20 Kasım ekstrede, 2 Aralık da ekstrede → güncel kayıt kalmaz
        s.add(statement(LocalDate(2026, 11, 30), tx(LocalDate(2026, 11, 20), "KAFE", 5_000)))
        assertEquals(listOf("MARKET"), s.liveStatement(key)!!.transactions.map { it.description })
        s.add(statement(LocalDate(2026, 12, 11)))
        assertNull(s.liveStatement(key))

        // Kalıcı depo da aynı durumda
        assertEquals(0, PayloadStore({ disk }, {}, { "x" }).statements.count { it.liveOf != null })
    }

    @Test fun liveCardIsNamedAfterTheRealCard() {
        val s = AppState(today)
        s.add(statement(LocalDate(2026, 11, 11)))
        assertEquals("Garanti BBVA •1234", s.cardNameOf(s.latestAll.single().cardKey()))
    }

    @Test fun quickExpenseGoesToTheLastUsedCardWithTheChosenCategory() {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, store = store, prefs = store)
        s.add(statement(LocalDate(2026, 11, 11)))
        s.add(CardStatement(Bank.ENPARA, "5678", LocalDate(2026, 11, 20), LocalDate(2026, 11, 30), Money(0), Money(0), Money(0), transactions = emptyList()))

        // Banka seçilmedi: ekstresi en yeni kart (Enpara)
        s.addQuickExpense(Money(12_050), "", erp.core.budget.SpendCategory.FOOD)
        val t = s.liveStatement("ENPARA-5678")!!.transactions.single()
        assertEquals(today, t.date)
        assertEquals("Yeme-içme", t.description)
        assertEquals(erp.core.budget.SpendCategory.FOOD, s.categoryOf(t))

        // Kart seçildi: Garanti; sonraki seçimsiz ekleme de oraya gider, listede de en başa geçer
        s.addQuickExpense(Money(4_000), "Getir yemek", erp.core.budget.SpendCategory.MARKET, "GARANTI-1234")
        s.addQuickExpense(Money(1_000), "Simit", null)
        val g = s.liveStatement("GARANTI-1234")!!.transactions
        assertEquals(listOf("Getir yemek", "Simit"), g.map { it.description })
        assertEquals(listOf("GARANTI-1234", "ENPARA-5678"), s.quickExpenseCards().map { it.first })
        // Bilinmeyen kart seçimi son kullanılana düşer
        s.addQuickExpense(Money(500), "Su", null, "ISBANK-0000")
        assertEquals(3, s.liveStatement("GARANTI-1234")!!.transactions.size)
        // Seçilen kategori, açıklamadaki anahtar kelimeden ("YEMEK") önce gelir
        assertEquals(erp.core.budget.SpendCategory.MARKET, s.categoryOf(g.first()))
    }

    @Test fun quickExpenseWithoutCardsDoesNothing() {
        val s = AppState(today)
        s.addQuickExpense(Money(1_000), "Kahve", null)
        assertEquals(0, s.statements.size)
    }
}
