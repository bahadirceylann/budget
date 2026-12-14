package erp.core

import erp.core.db.EncryptedDb
import erp.core.db.ErpRepository
import erp.core.io.CsvStatementParser
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

/** Ekran görüntüsünden eklenen canlı hareketler masaüstü veritabanında kartlarına bağlı kalmalı. */
class LiveStatementStorageTest {
    private val day = LocalDate(2026, 12, 8)
    private fun live(cardKey: String, desc: String): Pair<CardStatement, String> {
        val tx = StatementTransaction(day, desc, Money(12_500), TxType.PURCHASE)
        val raw = CsvStatementParser.writeLive("Kart", cardKey.substringAfter('-'), cardKey, listOf(tx))
        return CsvStatementParser.parse(raw) to raw
    }

    @Test fun liveOfSurvivesSaveAndLoad() {
        val repo = ErpRepository(EncryptedDb.inMemory())
        val (st, raw) = live("GARANTI-1234", "KAHVE DUNYASI")
        assertEquals("GARANTI-1234", st.liveOf)
        repo.saveStatement(st, raw, "2026-12-08")
        assertEquals("GARANTI-1234", repo.loadStatements().single().liveOf)
    }

    @Test fun twoCardsWithTheSameLastDigitsKeepTheirLiveTransactions() {
        val repo = ErpRepository(EncryptedDb.inMemory())
        listOf(live("GARANTI-1234", "MIGROS"), live("ISBANK-1234", "A101")).forEach { (s, r) -> repo.saveStatement(s, r, "2026-12-08") }
        val loaded = repo.loadStatements()
        assertEquals(setOf("GARANTI-1234", "ISBANK-1234"), loaded.mapNotNull { it.liveOf }.toSet())
        assertEquals(setOf("MIGROS", "A101"), loaded.flatMap { it.transactions }.map { it.description }.toSet())
    }

    @Test fun oldLiveRowIdsAreMovedSoDeletingWorks() {
        val driver = EncryptedDb.inMemory()
        val repo = ErpRepository(driver)
        val (st, raw) = live("GARANTI-1234", "MIGROS")
        repo.saveStatement(st, raw, "2026-12-08")
        // Önceki sürümün yazdığı kimlik: OTHER-son4-tarih
        val old = "OTHER-1234-$day"
        // Eski sürüm satırını taklit ederken iki tablo sırayla değiştiği için yabancı anahtar denetimi kısa süre kapatılır
        driver.execute(null, "PRAGMA foreign_keys = OFF", 0)
        driver.execute(null, "UPDATE card_transaction SET statement_id = '$old'", 0)
        driver.execute(null, "UPDATE card_statement SET id = '$old'", 0)
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        assertEquals(1, repo.normalizeStatementIds())
        assertEquals(0, repo.normalizeStatementIds())
        assertEquals(listOf("MIGROS"), repo.loadStatements().single().transactions.map { it.description })
        repo.deleteStatement(repo.statementId(st))
        assertTrue(repo.loadStatements().isEmpty())
    }

    @Test fun regularStatementKeysAreUnchanged() {
        val s = CardStatement(Bank.GARANTI, "1234", day, day, Money(0), Money(0), Money(0), transactions = emptyList())
        assertEquals("GARANTI-1234-$day", s.storageKey())
        assertNull(CsvStatementParser.liveOf("#KISISEL-ERP-CSV 1\nkart;Hesap;5678\n2026-12-01;X;100"))
    }
}
