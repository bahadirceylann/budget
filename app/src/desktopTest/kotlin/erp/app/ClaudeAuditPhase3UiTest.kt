package erp.app

import erp.core.backup.BackupPayload
import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Claude denetim raporu Faz 3: 2.4 telefonda ekstre başına dosya, 6.1 kayıt hataları yutulmaz. */
class ClaudeAuditPhase3UiTest {
    private fun raw(last4: String, desc: String) = "#KISISEL-ERP-CSV 1\nkart;Hesap $last4;$last4\n2026-12-01;$desc;100"

    private class Disk {
        var main: String? = null
        var mainWrites = 0
        val files = LinkedHashMap<String, String>()
        val blobWrites = mutableListOf<String>()
        fun store() = PayloadStore({ main }, { main = it; mainWrites++ }, { "2026-12-03T10:00:00" }, blobs = object : PayloadStore.BlobStore {
            override fun names() = files.keys.toList()
            override fun read(name: String) = files[name]!!
            override fun write(name: String, content: String) { files[name] = content; blobWrites += name }
            override fun delete(name: String) { files.remove(name) }
        })
    }

    @Test
    fun userDataChangeWritesOnlyTheMainFile() {
        val d = Disk()
        val store = d.store()
        store.restore(raw("1111", "MIGROS"))
        store.restore(raw("2222", "A101"))
        assertEquals(2, d.files.size)
        assertTrue((d.main ?: "").length < 400, "ana dosyada ekstre metni yok")
        d.blobWrites.clear(); d.mainWrites = 0

        store.saveUserData(UserData(subscriptions = listOf(Subscription("s", "Müzik", Money(9_999), renewalAnchor = LocalDate(2026, 1, 5)))))
        assertEquals(1, d.mainWrites)
        assertEquals(emptyList(), d.blobWrites)

        val again = d.store()
        assertEquals(setOf("MIGROS", "A101"), again.statements.flatMap { it.transactions }.map { it.description }.toSet())
        assertEquals("Müzik", again.userData.subscriptions.single().name)

        again.delete(again.statements.first { it.cardLast4 == "1111" })
        assertEquals(1, d.files.size)
        assertEquals(1, d.store().statements.size)
    }

    @Test
    fun oldSingleFileIsSplitOnOpenWithoutLoss() {
        val d = Disk()
        d.main = BackupPayload(createdAt = "x", statements = listOf(BackupPayload.RawStatement(raw("3333", "SHELL"), "x")), userData = UserData()).encode()
        val store = d.store()
        assertEquals(1, d.files.size)
        assertEquals(emptyList(), BackupPayload.decode(d.main!!).statements)
        assertEquals(listOf("SHELL"), d.store().statements.single().transactions.map { it.description })
        assertEquals(1, store.export("y").statements.size, "yedek yine bütün ekstreleri içerir")
    }

    @Test
    fun unreadableStatementFileIsLeftAlone() {
        val d = Disk()
        d.store().restore(raw("4444", "BIM"))
        d.files["bozuk.bin"] = "{çöp"
        val store = d.store()
        assertEquals(1, store.unreadableStatements)
        store.saveUserData(UserData())
        assertTrue("bozuk.bin" in d.files)
    }

    @Test
    fun failedSettingWriteIsReported() {
        val failing = object : Prefs {
            override fun set(key: String, value: String?) = error("disk dolu")
        }
        val s = AppState(LocalDate(2026, 12, 3), prefs = failing)
        s.setRemindersEnabledValue(false)
        assertTrue("disk dolu" in (s.notice?.text ?: ""), s.notice?.text)
    }
}
