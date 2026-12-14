package erp.app

import kotlinx.datetime.LocalDate
import kotlin.test.*

/** 2.6: uygulama gece boyunca açık kalınca "bugün" ilerler ve tarihe bağlı önbellekler yenilenir. */
class TodayRefreshTest {
    @Test fun dayChangeAdvancesTodayAndRefreshesCaches() {
        val s = AppState(LocalDate(2026, 12, 8))
        val rev = s.statementRevision
        s.refreshToday(LocalDate(2026, 12, 8))
        assertEquals(rev, s.statementRevision, "aynı gün bir şey değişmez")
        s.refreshToday(LocalDate(2026, 12, 9))
        assertEquals(LocalDate(2026, 12, 9), s.today)
        assertTrue(s.statementRevision > rev)
        assertEquals(LocalDate(2026, 12, 1), s.monthPlan().month)
    }
}
