package erp.app

import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Claude denetim raporu Faz 1: 3.2 geri alma ve silme öncesi yedek, 5.1 Anahtar Zinciri yardımcısı. */
class ClaudeAuditPhase1UiTest {
    private val sub = Subscription("s1", "Müzik", Money(9_999), renewalAnchor = LocalDate(2026, 1, 5))

    private class FakeBackup(private val copy: String?) : BackupService {
        var calls = 0
        override fun status() = BackupService.Status(null, false, "", false)
        override suspend fun backupNow(password: CharArray?, remember: Boolean): String? = null
        override fun setAuto(enabled: Boolean) {}
        override fun chooseFolder(): String? = null
        override fun forgetPassword() {}
        override fun pickBackupFile(onPicked: (String) -> Unit) {}
        override fun restore(path: String, password: CharArray) = error("yok")
        override fun safetyCopyBeforeDelete(): String? { calls++; return copy }
    }

    private fun state(backup: BackupService? = null): AppState {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        return AppState(LocalDate(2026, 12, 3), UserData(subscriptions = listOf(sub)), persist = store::saveUserData, store = store, prefs = store, backup = backup)
    }

    @Test
    fun laterNoticeDoesNotEraseUndo() {
        val s = state()
        s.deleteData(setOf(DataPart.SUBSCRIPTIONS))
        val undo = assertNotNull(s.notice?.action)
        s.notify("Kurlar güncellendi")
        assertEquals(undo, s.notice?.action)
        assertTrue("Kurlar güncellendi" in s.notice!!.text)
        s.notice!!.action!!.invoke()
        assertEquals(listOf(sub), s.data.subscriptions)
    }

    @Test
    fun bulkDeleteWritesSafetyCopyFirst() {
        val backup = FakeBackup("silme-oncesi-2026-12-03 10.00.00.erpyedek")
        val s = state(backup)
        s.deleteData(setOf(DataPart.SUBSCRIPTIONS))
        assertEquals(1, backup.calls)
        assertTrue("silme-oncesi-2026-12-03" in s.notice!!.text)
    }

    /** Yalnızca macOS'ta, swiftc varsa: yardımcı derlenir, test kaydını yazar, okur ve siler. */
    @Test
    fun keychainHelperRoundTrip() {
        if ("mac" !in System.getProperty("os.name").lowercase() || !File("/usr/bin/swiftc").canExecute()) return
        val dir = Files.createTempDirectory("budget-kc").toFile()
        val h = KeychainHelper(dir)
        if (!h.available()) return
        val service = "BudgetTest-${System.nanoTime()}"
        try {
            assertEquals(KeychainHelper.Result.Missing, h.get(service, "a"))
            val secret = byteArrayOf(0, 1, 0x7f, -1, 42)
            assertTrue(h.set(service, "a", "Budget test", secret))
            val found = assertIs<KeychainHelper.Result.Found>(h.get(service, "a"))
            assertTrue(secret.contentEquals(found.data))
        } finally {
            h.delete(service, "a")
            dir.deleteRecursively()
        }
    }
}
