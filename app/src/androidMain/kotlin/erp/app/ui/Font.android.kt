package erp.app.ui

import android.content.res.AssetManager
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private var appFontFamily: FontFamily? = null

/**
 * Inter yazı tipini uygulamanın içeriğinden (assets/fonts, masaüstüyle aynı dosyalar) yükler; iOS ve masaüstüyle
 * aynı görünüm için. İlk ekran çizilmeden önce çağrılır; dosya yoksa sistem yazı tipi kalır.
 */
fun loadAndroidFonts(assets: AssetManager) {
    if (appFontFamily != null) return
    val names = runCatching { assets.list("fonts")?.toSet() }.getOrNull().orEmpty()
    val fonts = listOf(
        "Inter-Regular" to FontWeight.Normal,
        "Inter-Medium" to FontWeight.Medium,
        "Inter-SemiBold" to FontWeight.SemiBold,
        "Inter-Bold" to FontWeight.Bold,
    ).filter { (name, _) -> "$name.ttf" in names }.map { (name, weight) -> Font("fonts/$name.ttf", assets, weight) }
    appFontFamily = fonts.takeIf { it.isNotEmpty() }?.let { FontFamily(it) }
}

internal actual fun loadAppFontFamily(): FontFamily? = appFontFamily
