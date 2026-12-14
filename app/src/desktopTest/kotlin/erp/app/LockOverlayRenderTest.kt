package erp.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Claude denetim raporu 3.1: kilit, açık pencereyi kapatmadan onun da üstünde çizilir. */
class LockOverlayRenderTest {
    private object NoLock : AppLock {
        override fun available() = true
        override fun authenticate(reason: String) = false
    }

    private fun center(img: Image): Int {
        val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(img.width, img.height) }
        img.readPixels(bmp)
        return bmp.getColor(img.width / 2, img.height / 2)
    }

    private fun blueish(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return b > 120 && b > r + 40 && b > g + 20
    }

    @Test
    fun lockCoversOpenDialogAndKeepsIt() {
        val s = AppState(LocalDate(2026, 12, 8), lock = NoLock, initialTheme = ThemeMode.LIGHT)
        s.locked = false
        s.dialog = Dialog.SubscriptionForm(null)
        val scene = ImageComposeScene(1200, 900, Density(1f)) { App(s) }
        try {
            repeat(10) { scene.render(it * 50_000_000L) }
            val open = scene.render(600_000_000L)
            assertTrue(!blueish(center(open)), "pencere görünmeli")
            s.locked = true
            repeat(10) { scene.render(700_000_000L + it * 50_000_000L) }
            val locked = scene.render(1_400_000_000L)
            System.getenv("LOCK_SHOTS")?.let { dir ->
                File(dir, "open.png").writeBytes(open.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                File(dir, "locked.png").writeBytes(locked.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            assertTrue(blueish(center(locked)), "kilit ekranı pencerenin üstünde olmalı")
            // Pencere kapanmadı: kilit açılınca aynı pencere (ve içindeki girdi) yerinde
            assertNotNull(s.dialog)
            assertEquals(Dialog.SubscriptionForm(null), s.dialog)
        } finally {
            scene.close()
        }
    }
}
