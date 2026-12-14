package erp.app

import erp.core.budget.Subscription
import erp.core.budget.UserData
import erp.core.budget.cardKey
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** Claude denetim raporu Faz 2: güncel hareket uzlaştırma, deneme süresi, kilit ve hatırlatmalar. */
class ClaudeAuditPhase2UiTest {
    private val today = LocalDate(2026, 12, 3)

    private fun state(data: UserData = UserData(), lock: AppLock? = null): AppState {
        var disk: String? = null
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-03T10:00:00" })
        return AppState(today, data, persist = store::saveUserData, store = store, prefs = store, lock = lock)
    }

    private fun tx(desc: String, amount: Long, date: LocalDate) = StatementTransaction(date, desc, Money(amount), TxType.PURCHASE)

    @Test
    fun cutDayEveningSpendingSurvivesTheStatement() {
        val s = state()
        val cut = LocalDate(2026, 11, 11)
        val old = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 10, 11), LocalDate(2026, 10, 21), Money(0), Money(0), Money(0), transactions = emptyList())
        s.add(old)
        s.addLiveTransactions("GARANTI-1234", listOf(
            tx("MIGROS", 10_000, LocalDate(2026, 11, 5)),        // ekstrede var (kesimden önce)
            tx("KAHVE DUNYASI", 9_000, cut),                    // kesim günü, ekstrede var
            tx("STEAM GAMES", 25_000, cut),                     // kesim günü akşamı, ekstreye girmedi
            tx("SHELL", 150_000, LocalDate(2026, 11, 13)),      // kesimden sonra
        ))
        val statement = CardStatement(Bank.GARANTI, "1234", cut, LocalDate(2026, 11, 21), Money(19_000), Money(0), Money(0),
            transactions = listOf(tx("MIGROS", 10_000, LocalDate(2026, 11, 5)), tx("KAHVE DUNYASI", 9_000, cut)))
        s.add(statement)
        val left = s.liveStatement(statement.cardKey())!!.transactions.map { it.description }
        assertEquals(listOf("STEAM GAMES", "SHELL"), left)
    }

    @Test
    fun noPaymentEventsDuringFreeTrial() {
        val sub = Subscription("s", "Disney Plus", Money(34_999), renewalAnchor = today, trialEnd = LocalDate(2026, 12, 13))
        val s = state(UserData(subscriptions = listOf(sub)))
        val events = paymentEvents(s, today, LocalDate(2027, 1, 31))
        assertFalse(events.any { it.kind == PayEvent.Kind.SUBSCRIPTION && it.date < LocalDate(2026, 12, 13) })
        assertTrue(events.any { it.kind == PayEvent.Kind.TRIAL })
        assertTrue(events.any { it.kind == PayEvent.Kind.SUBSCRIPTION && it.date == LocalDate(2027, 1, 3) })
    }

    @Test
    fun desktopRemindersHideAmountsWhenAsked() {
        val sub = Subscription("s", "Netflix", Money(22_999), renewalAnchor = LocalDate(2026, 12, 4))
        val s = state(UserData(subscriptions = listOf(sub)))
        s.hideAmounts = true
        try {
            val texts = s.pendingReminders().map { it.second }
            assertTrue(texts.isNotEmpty())
            assertTrue(texts.none { "229" in it })
        } finally {
            s.hideAmounts = false
        }
    }

    private object AlwaysLock : AppLock {
        override fun available() = true
        override fun authenticate(reason: String) = true
    }

    @Test
    fun idleLockCountsTimeAsleep() {
        val s = state(lock = AlwaysLock)
        s.locked = false
        s.setLockEnabledValue(true)
        var now = kotlin.time.Clock.System.now()
        s.wallClock = { now }
        s.touch()
        now += 9.minutes
        s.lockIfIdle()
        assertFalse(s.locked)
        // Mac uykudayken geçen süre (monoton saatte görünmez) duvar saatinde sayılır
        now += 2.minutes
        s.lockIfIdle()
        assertTrue(s.locked)
    }

    @Test
    fun netWorthIncludesSpendingAfterTheCut() {
        val s = state()
        s.add(CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 11, 11), LocalDate(2026, 11, 21), Money(100_000), Money(0), Money(0), transactions = emptyList()))
        val before = s.netWorth().cardDebt
        s.addLiveTransactions("GARANTI-1234", listOf(tx("SHELL", 150_000, LocalDate(2026, 11, 20))))
        assertEquals(before + Money(150_000), s.netWorth().cardDebt)
    }
}
