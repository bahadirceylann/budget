package erp.app

import erp.core.budget.Currency
import erp.core.budget.UserData
import erp.core.model.CardStatement
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Denetim raporu 6.1: AppState'ten ayrılan hizmetler ve kayıt hatalarının kullanıcıya bildirilmesi. */
class AppStateServicesTest {
    private val today = LocalDate(2026, 12, 9)

    /** Okuma çalışır, her yazma hata verir (disk dolu / kilitli veritabanı). */
    private class FailingPrefs : Prefs {
        override fun get(key: String): String? = null
        override fun set(key: String, value: String?) = throw IllegalStateException("disk dolu")
    }

    private class Prefs2 : Prefs {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class FailingStore : StatementStore {
        override fun setCardLabel(cardKey: String, label: String?) = throw IllegalStateException("disk dolu")
        override fun setCardState(cardKey: String, state: String?) = throw IllegalStateException("disk dolu")
    }

    @Test
    fun failedSettingWritesAreReportedToTheUser() {
        val s = AppState(today, prefs = FailingPrefs())
        s.setNotificationEnabled(NotificationType.SUGGESTION, true)
        assertTrue(s.notice?.text.orEmpty().contains("disk dolu"), s.notice?.text)
        s.notice = null
        s.setRemindersEnabledValue(false)
        assertTrue(s.notice?.text.orEmpty().contains("disk dolu"), s.notice?.text)
        s.notice = null
        s.setLockEnabledValue(true)
        assertTrue(s.notice?.text.orEmpty().contains("disk dolu"), s.notice?.text)
    }

    @Test
    fun failedCardLabelWriteIsReportedAndNotShown() {
        val s = AppState(today, store = FailingStore())
        val st = CardStatement(erp.core.model.Bank.GARANTI, "1234", LocalDate(2026, 12, 1), LocalDate(2026, 12, 11),
            erp.core.model.Money(0), erp.core.model.Money(0), erp.core.model.Money(0), transactions = emptyList())
        s.add(st)
        s.setCardLabel(st, "Maaş kartı")
        assertTrue(s.notice != null, "hata bildirilmeli")
        assertFalse(s.cardLabels.values.contains("Maaş kartı"))
    }

    @Test
    fun servicesShareStateWithTheFacade() {
        val s = AppState(today, UserData(), prefs = Prefs2())
        s.setLockEnabledValue(true)
        assertTrue(s.lockController.enabled && s.lockEnabled)
        s.dismissNotifications(listOf("a"))
        assertTrue(s.reminders.isDismissed("a") && s.isNotificationRead("a"))
        s.setFxRate(Currency.USD, 42.5)
        assertEquals(42.5, s.data.fxRates[Currency.USD])
    }
}
