package erp.app

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LockShortcutTest {
    // Test için olay üretmenin tek yolu Compose'un iç API'si
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun cmd(key: Key) = KeyEvent(key = key, type = KeyEventType.KeyDown, isMetaPressed = true)

    @Test fun shortcutsDoNothingWhileLocked() {
        var imported = false
        val s = AppState(LocalDate(2026, 12, 8))
        s.importStatements = { imported = true }
        s.locked = true
        val before = s.screen
        val hidden = s.hideAmounts
        listOf(Key.O, Key.K, Key.H, Key.B, Key.Two).forEach {
            assertFalse(handleShortcut(s, cmd(it)))
        }
        assertFalse(imported)
        assertNull(s.dialog)
        assertEquals(before, s.screen)
        assertEquals(hidden, s.hideAmounts)
        // Kilit açılınca aynı kısayollar yine çalışır
        s.locked = false
        assertTrue(handleShortcut(s, cmd(Key.O)))
        assertTrue(imported)
    }
}
