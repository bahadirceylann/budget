package erp.app

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Abonelik önerisi bildirimi: varsayılan kapalı; görülen öneriler tek tek hatırlanır. */
class SuggestionNoticeTest {
    private val today = LocalDate(2026, 12, 3)

    @Test fun suggestionsAreOffByDefaultButCanBeTurnedOn() {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        val s = AppState(today, prefs = store)
        assertFalse(s.isNotificationEnabled(NotificationType.SUGGESTION))
        assertTrue(s.isNotificationEnabled(NotificationType.OVERDUE))
        s.setNotificationEnabled(NotificationType.SUGGESTION, true)
        // Hepsi açık olsa da seçim kalıcıdır; yeniden açılışta varsayılana dönmez
        assertTrue(AppState(today, prefs = PayloadStore({ disk }, {}, { "x" })).isNotificationEnabled(NotificationType.SUGGESTION))
    }

    @Test fun seenSuggestionsAreRememberedOneByOne() {
        val s = AppState(today)
        s.markNotificationsSeen(listOf("subs|netflix,spotify,youtube"))
        assertTrue(SUGGESTION_KEY + "spotify" in s.seenNotifications)
    }
}
