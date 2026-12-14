package erp.app

import erp.core.backup.BackupPayload
import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Faz 3 · iOS: Keychain anahtarlı veri dosyası (Savant M7), geri yükleme güvenliği (Antigravity 4.4) ve ayar yarışı. */
class Phase3IosDataTest {
    private val crypto = MobileDataTest.JvmPrimitives

    private class FakeKeys(var result: DataFileCipher.KeyStore.Result = DataFileCipher.KeyStore.Result.Missing) : DataFileCipher.KeyStore {
        var created = 0
        override fun load() = result
        override fun create(key: ByteArray) { created++; result = DataFileCipher.KeyStore.Result.Found(key) }
    }

    /** Disk yerine bellekte tek dosya. */
    private class Disk(var bytes: ByteArray? = null)

    private fun store(disk: Disk, cipher: DataFileCipher, preserved: MutableList<String> = mutableListOf()) = PayloadStore(
        read = { disk.bytes?.let(cipher::decode) },
        write = { disk.bytes = cipher.encode(it) },
        now = { "2026-12-08T10:00:00" },
        preserveCorrupt = { "kopya".also { preserved += it } },
    )

    private val data = UserData(subscriptions = listOf(Subscription("s1", "Müzik", Money(5_999), renewalAnchor = LocalDate(2026, 12, 9))))

    @Test fun dataFileIsEncryptedAndReadsBack() {
        val keys = FakeKeys()
        val disk = Disk()
        store(disk, DataFileCipher(crypto, keys)).saveUserData(data)
        assertEquals(1, keys.created)
        assertFalse(disk.bytes!!.decodeToString().contains("Müzik"), "dosyada düz metin kalmasın")
        val again = store(disk, DataFileCipher(crypto, keys))
        assertEquals(data, again.userData)
        assertEquals(1, keys.created, "var olan anahtar yeniden üretilmez")
    }

    @Test fun legacyPlainFileIsReadAndRewrittenEncrypted() {
        val plain = BackupPayload(createdAt = "2026-12-01T00:00:00", statements = emptyList(), userData = data).encode().encodeToByteArray()
        val disk = Disk(plain)
        val cipher = DataFileCipher(crypto, FakeKeys())
        val s = store(disk, cipher)
        assertEquals(data, s.userData)
        assertTrue(cipher.wasPlain)
        assertTrue(s.rewrite())
        assertTrue(cipher.isSealed(disk.bytes!!))
    }

    @Test fun keychainErrorNeverOverwritesTheFile() {
        val keys = FakeKeys()
        val disk = Disk()
        store(disk, DataFileCipher(crypto, keys)).saveUserData(data)
        val before = disk.bytes!!.copyOf()
        val preserved = mutableListOf<String>()
        val s = store(disk, DataFileCipher(crypto, FakeKeys(DataFileCipher.KeyStore.Result.Unavailable("-25308"))), preserved)
        assertNotNull(s.writeBlocked)
        assertTrue(preserved.isEmpty(), "geçici hata bozuk dosya sayılmaz")
        assertFailsWith<IllegalStateException> { s.saveUserData(UserData()) }
        assertTrue(before.contentEquals(disk.bytes!!))
    }

    @Test fun lostKeyKeepsTheFileAsideAndStartsFresh() {
        val disk = Disk()
        store(disk, DataFileCipher(crypto, FakeKeys())).saveUserData(data)
        val preserved = mutableListOf<String>()
        val keys = FakeKeys()   // anahtar yok (ör. şifresiz cihaz yedeğinden geri yüklendi)
        val s = store(disk, DataFileCipher(crypto, keys), preserved)
        assertEquals(listOf("kopya"), preserved)
        assertEquals("kopya", s.recoveredAs)
        assertTrue(s.isEmpty)
        assertEquals(0, keys.created, "okurken anahtar üretilmez")
    }

    private fun backupWith(store: PayloadStore, saved: MutableMap<String, ByteArray>, incoming: BackupPayload, failSave: Boolean = false): MobileBackup {
        val fmt = BackupFormat(crypto)
        val file = fmt.encrypt(incoming, "pw".toCharArray())
        return MobileBackup(store, fmt, { "2026-12-08T11:22:33" }, {}, { file },
            { n, b -> if (failSave) error("disk dolu"); saved[n] = b; "/belgeler/$n" }, "Dosyalar › Budget")
    }

    @Test fun restoreKeepsASafetyCopyOfCurrentData() {
        val s = store(Disk(), DataFileCipher(crypto, FakeKeys())).apply { saveUserData(data) }
        val saved = mutableMapOf<String, ByteArray>()
        val r = backupWith(s, saved, BackupPayload(createdAt = "2026-11-01T00:00:00", statements = emptyList(), userData = UserData())).restore("/x.erpyedek", "pw".toCharArray())
        val name = saved.keys.single()
        assertEquals("Budget geri yükleme öncesi 2026-12-08 11.22.33.erpyedek", name)
        assertEquals(data, BackupFormat(crypto).decrypt(saved.getValue(name), "pw".toCharArray()).userData)
        assertContains(r.summary, name)
        assertEquals(UserData(), s.userData)
    }

    @Test fun restoreIsCancelledWhenTheSafetyCopyFails() {
        val s = store(Disk(), DataFileCipher(crypto, FakeKeys())).apply { saveUserData(data) }
        assertFailsWith<IllegalStateException> {
            backupWith(s, mutableMapOf(), BackupPayload(createdAt = "2026-11-01T00:00:00", statements = emptyList(), userData = UserData()), failSave = true).restore("/x", "pw".toCharArray())
        }
        assertEquals(data, s.userData)
    }

    @Test fun backupWhoseStatementsAllFailIsRejected() {
        val s = store(Disk(), DataFileCipher(crypto, FakeKeys())).apply { saveUserData(data) }
        val bad = BackupPayload(createdAt = "2026-11-01T00:00:00", statements = listOf(BackupPayload.RawStatement("bu bir ekstre değil", "2026-11-01T00:00:00")), userData = UserData())
        val e = assertFailsWith<IllegalStateException> { s.replaceWith(bad) }
        assertContains(e.message!!, "dokunulmadı")
        assertEquals(data, s.userData)
    }

    @Test fun restoredSettingsArePushedToThePlatform() {
        var pushed = 0
        val st = AppState(LocalDate(2026, 12, 8)).apply { onRestored = { pushed++ } }
        st.replaceAll(BackupService.Restored(emptyList(), UserData(), emptyMap(), emptyMap(), "ok", theme = ThemeMode.DARK))
        assertEquals(1, pushed)
        assertEquals(ThemeMode.DARK, st.theme)
    }
}
