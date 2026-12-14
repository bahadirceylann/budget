package erp.app

import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import erp.core.text.Language
import erp.core.text.tr
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Denetim raporu 3.3: dil değişince metinler yenilenir ama arayüz baştan kurulmaz (yarım formlar korunur). */
class LanguageSwitchTest {
    @Test
    fun textsFollowTheLanguageWhileRememberedStateSurvives() {
        val s = AppState(LocalDate(2026, 12, 9))
        s.setLanguageValue(Language.TURKISH)
        val forms = mutableListOf<Any>()
        val texts = mutableListOf<String>()
        val scene = ImageComposeScene(300, 100, Density(1f)) {
            val form = remember { Any() }        // açık bir formun yazılmış girdisi yerine
            val label = tr("Kaydet", "Save")
            SideEffect { forms += form; texts += label }
            Text(label)
        }
        try {
            scene.render(0)
            s.setLanguageValue(Language.ENGLISH)
            scene.render(100_000_000L)
            assertEquals("Save", texts.last())
            assertEquals("Kaydet", texts.first())
            assertSame(forms.first(), forms.last())
        } finally {
            scene.close()
            s.setLanguageValue(Language.TURKISH)
        }
    }

    @Test
    fun openDialogStaysOpenAcrossLanguageChange() {
        val s = AppState(LocalDate(2026, 12, 9), initialTheme = ThemeMode.LIGHT)
        s.dialog = Dialog.SubscriptionForm(null)
        val scene = ImageComposeScene(1200, 900, Density(1f)) { App(s) }
        try {
            repeat(5) { scene.render(it * 50_000_000L) }
            s.setLanguageValue(Language.ENGLISH)
            repeat(5) { scene.render(300_000_000L + it * 50_000_000L) }
            assertEquals(Dialog.SubscriptionForm(null), s.dialog)
        } finally {
            scene.close()
            s.setLanguageValue(Language.TURKISH)
        }
    }
}
