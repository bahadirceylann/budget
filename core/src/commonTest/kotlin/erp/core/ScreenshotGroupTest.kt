package erp.core

import erp.core.model.*
import erp.core.parse.LiveImport
import erp.core.parse.ScreenshotResult
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Farklı bankaların görüntüleri birlikte seçilince her banka ayrı bölüm olur. */
class ScreenshotGroupTest {
    private fun tx(day: Int, desc: String, minor: Long) = StatementTransaction(LocalDate(2026, 11, day), desc, Money(minor), TxType.PURCHASE)

    @Test fun imagesAreGroupedByBank() {
        val results = listOf(
            ScreenshotResult(Bank.ISBANK, "1111", listOf(tx(20, "KAFE", 5_000))),
            ScreenshotResult(Bank.GARANTI, null, listOf(tx(21, "MARKET", 20_000))),
            ScreenshotResult(null, null, listOf(tx(22, "BILINMEYEN", 1_000))),
            ScreenshotResult(Bank.ISBANK, null, listOf(tx(20, "KAFE", 5_000), tx(19, "ECZANE", 7_000))),
            ScreenshotResult(Bank.ENPARA, "3333", listOf(tx(18, "KITAP", 9_000))),
        )
        val groups = LiveImport.groupByBank(results)
        assertEquals(listOf(Bank.ISBANK, Bank.GARANTI, Bank.ENPARA, null), groups.map { it.bank })
        val isbank = groups.first()
        assertEquals(listOf(0, 3), isbank.images)
        assertEquals("1111", isbank.cardLast4)
        // Üst üste binen görüntülerdeki aynı hareket bir kez sayılır
        assertEquals(listOf("KAFE", "ECZANE"), isbank.transactions.map { it.description })
        assertEquals(listOf(2), groups.last().images)
    }
}
