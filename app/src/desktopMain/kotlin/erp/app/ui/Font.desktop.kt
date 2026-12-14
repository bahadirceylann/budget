package erp.app.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

private object FontLoader

private val cachedFontFamily: FontFamily? by lazy {
    val cl = FontLoader::class.java.classLoader
    val weights = listOf(
        "Inter-Regular" to FontWeight.Normal,
        "Inter-Medium" to FontWeight.Medium,
        "Inter-SemiBold" to FontWeight.SemiBold,
        "Inter-Bold" to FontWeight.Bold,
    )
    val fonts = weights.mapNotNull { (name, weight) ->
        val bytes = cl?.getResourceAsStream("fonts/$name.ttf")?.use { it.readBytes() } ?: return@mapNotNull null
        runCatching { Font(identity = name, data = bytes, weight = weight) }.getOrNull()
    }
    fonts.takeIf { it.isNotEmpty() }?.let { FontFamily(it) }
}

internal actual fun loadAppFontFamily(): FontFamily? = cachedFontFamily
