package erp.app

import erp.core.budget.Bill
import erp.core.budget.BillType
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.*

/** Bildirimler: okundu işaretleme, silme ve rozetin yalnızca okunmamışları sayması. */
class NotificationReadDeleteTest {
    private val today = LocalDate(2026, 12, 3)
    private fun bill(id: String, title: String) = Bill(id, title, BillType.ELECTRICITY, Money(45_000), LocalDate(2026, 11, 1), dueDate = LocalDate(2026, 11, 28))

    private fun state(): Pair<AppState, () -> String?> {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, prefs = store)
        s.update { it.copy(bills = listOf(bill("b1", "Elektrik"), bill("b2", "Su"))) }
        return s to { disk }
    }

    private fun AppState.unread() = notifications(this).count { !isNotificationRead(it.id) }

    @Test fun readAndDeleteAreRememberedAndOnlyUnreadAreCounted() {
        val (s, disk) = state()
        assertEquals(2, s.unread())
        val elektrik = notifications(s).single { it.title == "Elektrik" }
        s.markNotificationsSeen(listOf(elektrik.id))
        assertEquals(1, s.unread(), "okunan rozetten düşer ama listede kalır")
        assertEquals(2, notifications(s).size)

        val su = notifications(s).single { it.title == "Su" }
        s.dismissNotifications(listOf(su.id))
        assertEquals(listOf("Elektrik"), notifications(s).map { it.title }, "silinen listeden kalkar")
        assertEquals(0, s.unread())

        // Uygulama yeniden açılınca da geçerli
        val again = AppState(today, prefs = PayloadStore({ disk() }, {}, { "x" }))
        again.update { it.copy(bills = listOf(bill("b1", "Elektrik"), bill("b2", "Su"))) }
        assertEquals(listOf("Elektrik"), notifications(again).map { it.title })
        assertEquals(0, again.unread())
    }

    @Test fun readSuggestionNoticeStopsCountingEvenWhileItsIdIsStale() {
        // Zil, bildirim listesini önbellekte tutarken kimlik "subs|a,b" kalır: okundu sayılmalı (eski rozet hatası)
        val (s, _) = state()
        s.markNotificationsSeen(listOf("subs|netflix,spotify"))
        assertTrue(s.isNotificationRead("subs|netflix,spotify"))
        assertFalse(s.isNotificationRead("subs|netflix,spotify,youtube"), "yeni öneri gelince yine okunmamış")
        s.dismissNotifications(listOf("subs|netflix,spotify,youtube"))
        assertTrue(s.isNotificationDismissed("subs|netflix,spotify,youtube"))
    }

    @Test fun readSuggestionStaysAfterEarlierDeleteAll() {
        // Telefondaki durum: daha önce tümü silinmişti (eski "subs|known" kaydı silinenlerde), sonra yeni öneri geldi
        val (s, _) = state()
        s.dismissNotifications(listOf("subs|known", "subs|netflix"))
        val id = "subs|netflix,spotify"
        assertFalse(s.isNotificationDismissed(id), "yeni öneri görünür")
        s.markNotificationsSeen(listOf(id))
        assertTrue(s.isNotificationRead(id))
        assertFalse(s.isNotificationDismissed(id), "okunan öneri kutuda kalır")
    }

    @Test fun readCanBeMadeUnreadAgain() {
        val (s, disk) = state()
        val elektrik = notifications(s).single { it.title == "Elektrik" }
        s.markNotificationsSeen(listOf(elektrik.id))
        s.markNotificationsUnread(listOf(elektrik.id))
        assertFalse(s.isNotificationRead(elektrik.id))
        assertEquals(2, s.unread())
        assertFalse(AppState(today, prefs = PayloadStore({ disk() }, {}, { "x" })).isNotificationRead(elektrik.id), "kalıcı")

        // Abonelik önerisi: tüm öneriler yeniden okunmamış olur
        val subs = "subs|netflix,spotify"
        s.markNotificationsSeen(listOf(subs))
        s.markNotificationsUnread(listOf(subs))
        assertFalse(s.isNotificationRead(subs))
    }
}
