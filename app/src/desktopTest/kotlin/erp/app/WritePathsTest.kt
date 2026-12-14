package erp.app

import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.model.*
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** Yazma yolları: yarıda kalan ya da başarısız yazım eski veriyi silmemeli, bozuk dosya ezilmemeli. */
class WritePathsTest {
    private val today = LocalDate(2026, 12, 3)
    private fun statement(bank: Bank, last4: String, cut: LocalDate) = CardStatement(
        bank, last4, cut, cut.plus(DatePeriod(days = 10)), Money(10_000), Money(2_000), Money(0), transactions = emptyList(),
    )
    private fun tx(desc: String, minor: Long) = StatementTransaction(LocalDate(2026, 11, 20), desc, Money(minor), TxType.PURCHASE)
    private val sub = Subscription("s1", "Müzik", Money(5_999), renewalAnchor = LocalDate(2026, 12, 9))

    // ---------------------------------------------------------------- PayloadStore

    @Test fun corruptFileWithoutCopyIsNeverOverwritten() {
        var disk: String? = "{bozuk-json"
        val store = PayloadStore({ disk }, { disk = it }, { "x" })
        assertNotNull(store.writeBlocked)
        assertFails { store.saveUserData(UserData(subscriptions = listOf(sub))) }
        store.set("theme", "DARK") // ayar yalnızca bellekte kalır, hata vermez
        assertEquals("{bozuk-json", disk, "okunamayan dosyanın üzerine yazılmamalı")
    }

    @Test fun corruptFileIsCopiedAsideBeforeAnyWrite() {
        var disk: String? = "{bozuk-json"
        var copy: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "x" }, preserveCorrupt = { copy = disk; "kurtarilan.json" })
        assertEquals("kurtarilan.json", store.recoveredAs)
        assertNull(store.writeBlocked)
        store.saveUserData(UserData(subscriptions = listOf(sub)))
        assertEquals("{bozuk-json", copy)
        assertEquals(1, PayloadStore({ disk }, {}, { "x" }).userData.subscriptions.size)
    }

    @Test fun unreadableFileIsNotTreatedAsMissing() {
        // iOS'ta cihaz kilitliyken dosya var ama okunamaz: boş sayılıp üzerine yazılmamalı
        var written = false
        val store = PayloadStore({ error("kilitli") }, { written = true }, { "x" }, preserveCorrupt = { null })
        assertNotNull(store.writeBlocked)
        assertFails { store.saveUserData(UserData()) }
        assertFalse(written)
    }

    @Test fun failedWriteLeavesMemoryUnchanged() {
        var disk: String? = null
        var fail = false
        val store = PayloadStore({ disk }, { if (fail) error("disk dolu") else disk = it }, { "x" })
        store.saveUserData(UserData(subscriptions = listOf(sub)))
        fail = true
        assertFails { store.saveUserData(UserData()) }
        assertEquals(1, store.userData.subscriptions.size, "yazılamayan değişiklik bellekte de görünmemeli")
        assertFails { store.restore(erp.core.io.CsvStatementParser.writeLive("Kart", "1234", "GARANTI-1234", listOf(tx("KAFE", 500)))) }
        assertTrue(store.statements.isEmpty())
    }

    // ---------------------------------------------------------------- Güncel hareketler

    @Test fun failedLiveRewriteKeepsTheOldTransactions() {
        var disk: String? = null
        var fail = false
        val store = PayloadStore({ disk }, { if (fail) error("disk dolu") else disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, store = store, prefs = store)
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 11, 11)))
        s.addLiveTransactions("GARANTI-1234", listOf(tx("KAFE", 5_000)))
        fail = true
        s.addLiveTransactions("GARANTI-1234", listOf(tx("MARKET", 20_000)))
        assertEquals(listOf("KAFE"), s.liveStatement("GARANTI-1234")!!.transactions.map { it.description })
        assertEquals(1, PayloadStore({ disk }, {}, { "x" }).statements.single { it.liveOf != null }.transactions.size)
    }

    @Test fun multiCardAddIsAllOrNothing() {
        var disk: String? = null
        val payload = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        // İkinci kartın yazımı başarısız olur
        val store = object : StatementStore by payload {
            override fun restore(raw: String): CardStatement? = if ("5678" in raw) error("disk dolu") else payload.restore(raw)
        }
        val s = AppState(today, store = store, prefs = payload)
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 11, 11)))
        s.add(statement(Bank.ENPARA, "5678", LocalDate(2026, 11, 11)))
        s.addLiveTransactions(mapOf("GARANTI-1234" to listOf(tx("KAFE", 5_000)), "ENPARA-5678" to listOf(tx("MARKET", 20_000))))
        assertNull(s.liveStatement("GARANTI-1234"), "ilk kart da geri alınmalı")
        assertNull(s.liveStatement("ENPARA-5678"))
        assertTrue(PayloadStore({ disk }, {}, { "x" }).statements.none { it.liveOf != null })
        assertTrue(s.notice!!.text.contains("hiçbir hareket eklenmedi"), s.notice!!.text)
    }

    // ---------------------------------------------------------------- Masaüstü dosya yazımı

    @Test fun atomicWriteReplacesOrLeavesTheOldFile() {
        val dir = Files.createTempDirectory("budget-yaz").toFile()
        val target = File(dir, "yedek.erpyedek").apply { writeText("eski") }
        writeAtomically(target, "yeni".toByteArray())
        assertEquals("yeni", target.readText())
        assertFalse(File(dir, "yedek.erpyedek.tmp").exists())

        assertFails { writeAtomically(File(dir, "olmayan-klasor/yedek.erpyedek"), "x".toByteArray()) }
        assertEquals("yeni", target.readText())
        dir.deleteRecursively()
    }
}
