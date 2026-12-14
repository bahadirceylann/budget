package erp.app.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import erp.app.IosFiles
import platform.Foundation.NSBundle

private val cachedFontFamily: FontFamily? by lazy {
    val weights = listOf(
        "Inter-Regular" to FontWeight.Normal,
        "Inter-Medium" to FontWeight.Medium,
        "Inter-SemiBold" to FontWeight.SemiBold,
        "Inter-Bold" to FontWeight.Bold,
    )
    val fonts = weights.mapNotNull { (name, weight) ->
        val path = NSBundle.mainBundle.pathForResource(name, ofType = "ttf") ?: return@mapNotNull null
        runCatching { Font(identity = name, data = IosFiles.readBytes(path), weight = weight) }.getOrNull()
    }
    fonts.takeIf { it.isNotEmpty() }?.let { FontFamily(it) }
}

internal actual fun loadAppFontFamily(): FontFamily? = cachedFontFamily
