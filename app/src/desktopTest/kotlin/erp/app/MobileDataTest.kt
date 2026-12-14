package erp.app

import erp.core.backup.BackupCrypto
import erp.core.backup.BackupPayload
import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Telefondaki veri deposu, yedek biçiminin masaüstüyle uyumu ve geri gezinme. */
class MobileDataTest {
    /** iOS'takiyle aynı arayüzün JVM karşılığı: ortak [BackupFormat] mantığını masaüstü biçimine karşı sınamak için. */
    internal object JvmPrimitives : CryptoPrimitives {
        override fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)
        override fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBytes: Int): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password, salt, iterations, keyBytes * 8)).encoded
        private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(aad)
        }
        override fun aesGcmSeal(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, key, iv, aad).doFinal(plain)
        override fun aesGcmOpen(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? =
            try { cipher(Cipher.DECRYPT_MODE, key, iv, aad).doFinal(sealed) } catch (e: AEADBadTagException) { null }
        override fun gzip(data: ByteArray): ByteArray = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(data) } }.toByteArray()
        override fun gunzip(data: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
    }

    private val payload = BackupPayload(
        createdAt = "2026-12-03T10:00:00", statements = emptyList(),
        userData = UserData(subscriptions = listOf(Subscription("s1", "Müzik", Money(5_999), renewalAnchor = LocalDate(2026, 12, 9)))),
        settings = mapOf("theme" to "DARK", "card_label:GARANTI-1234" to "Ana kart"),
    )

    @Test
    fun commonFormatReadsAndWritesDesktopBackups() {
        val pw = "parola-çok-gizli".toCharArray()
        val fmt = BackupFormat(JvmPrimitives)
        assertEquals(payload, fmt.decrypt(BackupCrypto.encrypt(payload, pw), pw))
        assertEquals(payload, BackupCrypto.decrypt(fmt.encrypt(payload, pw), pw))
        assertFailsWith<WrongPasswordException> { fmt.decrypt(BackupCrypto.encrypt(payload, pw), "yanlis-parola".toCharArray()) }
        assertFailsWith<NotABackupException> { fmt.decrypt("merhaba".encodeToByteArray(), pw) }
    }

    @Test
    fun uiPrefsDoNotRewriteTheDataFile() {
        var disk: String? = null
        var writes = 0
        val old = PayloadStore({ disk }, { disk = it; writes++ }, { "x" })
        old.set("last_screen", "PLAN")      // önceki sürüm: dosyada duruyor
        val light = mutableMapOf<String, String>()
        val ui = object : Prefs {
            override fun get(key: String) = light[key]
            override fun set(key: String, value: String?) { if (value == null) light.remove(key) else light[key] = value }
        }
        val store = PayloadStore({ disk }, { disk = it; writes++ }, { "x" }, uiPrefs = ui)
        assertEquals("PLAN", store.get("last_screen"), "eski değer okunur")
        writes = 0
        store.set("last_screen", "GOALS")    // eski kopya bir kez silinir
        assertEquals(1, writes)
        repeat(20) { i -> store.set("last_screen", if (i % 2 == 0) "PLAN" else "STATS"); store.set("sidebar_collapsed", "${i % 2}") }
        assertEquals(1, writes, "sayfa geçişleri veri dosyasını yeniden yazmaz")
        assertEquals("STATS", store.get("last_screen"))
        store.set("theme", "DARK")           // diğer ayarlar yine dosyada
        assertEquals(2, writes)
    }

    @Test
    fun payloadStorePersistsAndRestoresKeepingDeviceSettings() {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        store.set("last_screen", "PLAN")
        store.saveUserData(UserData(incomes = emptyList()))
        val r = store.replaceWith(payload)
        assertEquals("Ana kart", r.labels["GARANTI-1234"])
        assertEquals(1, r.data.subscriptions.size)

        val reopened = PayloadStore({ disk }, { disk = it }, { "x" })
        assertEquals("PLAN", reopened.get("last_screen"), "cihaza özgü ayar geri yüklemeden sonra da kalır")
        assertEquals("DARK", reopened.get("theme"))
        assertEquals(1, reopened.userData.subscriptions.size)
        assertFalse("last_screen" in reopened.export("t").settings, "cihaza özgü ayar yedeğe girmez")

        val state = AppState(LocalDate(2026, 12, 3), initialTheme = ThemeMode.LIGHT)
        state.replaceAll(r)
        assertEquals(ThemeMode.DARK, state.theme, "geri yüklemeden hemen sonra tema güncellenir")

        val corrupt = PayloadStore({ "{bozuk-json" }, {}, { "x" }, preserveCorrupt = { "kurtarilan.json" })
        assertEquals("kurtarilan.json", corrupt.recoveredAs)
    }

    @Test
    fun backClosesDialogsFirstThenAlwaysGoesToOverview() {
        val s = AppState(LocalDate(2026, 12, 3))
        assertFalse(s.canGoBack, "genel bakışta geri yok")
        s.screen = Screen.PLAN
        s.screen = Screen.BILLS
        s.dialog = Dialog.Palette
        assertTrue(s.back()); assertNull(s.dialog); assertEquals(Screen.BILLS, s.screen)
        assertEquals(Screen.OVERVIEW, s.previousScreen)
        assertTrue(s.back()); assertEquals(Screen.OVERVIEW, s.screen, "önceki sayfaya değil, genel bakışa döner")
        assertFalse(s.canGoBack)
        assertFalse(s.back())
    }

    @Test
    fun notificationCenterListsOverdueBillsAndTracksSeen() {
        val today = LocalDate(2026, 12, 3)
        val s = AppState(today)
        val bill = erp.core.budget.Bill("b1", "Elektrik", erp.core.budget.BillType.ELECTRICITY, erp.core.model.Money(45_000),
            LocalDate(2026, 11, 1), dueDate = LocalDate(2026, 11, 28))
        s.update { it.copy(bills = listOf(bill)) }
        val items = notifications(s)
        val late = items.single { it.title == "Elektrik" }
        assertEquals(AppNotification.Kind.URGENT, late.kind)
        assertTrue("gecikti" in late.body)
        s.markNotificationsSeen(items.map { it.id })
        assertTrue(notifications(s).all { it.id in s.seenNotifications })
        late.open(s); assertEquals(Screen.BILLS, s.screen)
    }
}
