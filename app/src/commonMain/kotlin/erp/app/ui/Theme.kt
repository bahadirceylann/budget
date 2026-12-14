package erp.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import erp.core.model.Bank
import erp.core.model.TxType

private val Light = lightColorScheme(
    primary = Color(0xFF2F5BEA), onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EAFF), onPrimaryContainer = Color(0xFF0B2A8A),
    background = Color(0xFFF5F6F8), surface = Color.White, surfaceVariant = Color(0xFFF0F2F5),
    onSurface = Color(0xFF15181E), onSurfaceVariant = Color(0xFF5D6472),
    outline = Color(0xFFDDE1E7), outlineVariant = Color(0xFFE9ECF0),
    error = Color(0xFFD23B3B), errorContainer = Color(0xFFFDECEC),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7D9BFF), onPrimary = Color(0xFF071A5C),
    primaryContainer = Color(0xFF1C2C66), onPrimaryContainer = Color(0xFFDCE4FF),
    background = Color(0xFF0F1115), surface = Color(0xFF171A20), surfaceVariant = Color(0xFF20242C),
    onSurface = Color(0xFFE8EAEE), onSurfaceVariant = Color(0xFF9AA2B1),
    outline = Color(0xFF2C313B), outlineVariant = Color(0xFF242830),
    error = Color(0xFFFF7373), errorContainer = Color(0xFF3A1D1F),
)

internal expect fun loadAppFontFamily(): FontFamily?

private fun Typography.withFont(family: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

@Composable
fun ErpTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val typography = remember { loadAppFontFamily()?.let { Typography().withFont(it) } ?: Typography() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = typography, content = content)
}

/** Kart yüzeyleri için banka renklerinden türetilmiş geçişler (logo/marka görseli kullanılmaz). */
val Bank.gradient: List<Color>
    get() = when (this) {
        Bank.GARANTI -> listOf(Color(0xFF0E7A4B), Color(0xFF14A36A), Color(0xFF0B5E5A))
        Bank.ISBANK -> listOf(Color(0xFF1B2F7A), Color(0xFF6B2C91), Color(0xFFC2306E))
        Bank.ENPARA -> listOf(Color(0xFF7A2C9E), Color(0xFFA548B8), Color(0xFFE0731E))
        Bank.AKBANK -> listOf(Color(0xFF8E1B1B), Color(0xFFC62828), Color(0xFFE5533D))
        Bank.YAPIKREDI -> listOf(Color(0xFF0B2A5B), Color(0xFF1C4E9A), Color(0xFF3A7BD5))
        Bank.ZIRAAT, Bank.HALKBANK -> listOf(Color(0xFF7A1424), Color(0xFFB0213A), Color(0xFF2F6FB0))
        Bank.VAKIFBANK, Bank.TEB, Bank.KUVEYTTURK -> listOf(Color(0xFF14522E), Color(0xFF1F7A47), Color(0xFFC9A227))
        Bank.QNB, Bank.DENIZBANK, Bank.ING -> listOf(Color(0xFF123A6B), Color(0xFF1E5FA0), Color(0xFFE07A1E))
        Bank.OTHER -> listOf(Color(0xFF37474F), Color(0xFF546E7A), Color(0xFF78909C))
    }

/** Uygulamanın genel vurgu geçişi (üst özet alanı). */
val HeroGradient = listOf(Color(0xFF1C3FAA), Color(0xFF2F5BEA), Color(0xFF5B3FD0))

/** Bankaları ayırt etmek için küçük renk vurguları (logo/marka kullanılmaz). */
val Bank.accent: Color
    get() = when (this) {
        Bank.GARANTI -> Color(0xFF1FA35B)
        Bank.ISBANK -> Color(0xFF2C5FB8)
        Bank.ENPARA -> Color(0xFF9B3FB5)
        Bank.AKBANK -> Color(0xFFD32F2F)
        Bank.YAPIKREDI -> Color(0xFF1C4E9A)
        Bank.ZIRAAT, Bank.HALKBANK -> Color(0xFFB0213A)
        Bank.VAKIFBANK, Bank.TEB, Bank.KUVEYTTURK -> Color(0xFF1F7A47)
        Bank.QNB, Bank.DENIZBANK, Bank.ING -> Color(0xFF1E5FA0)
        Bank.OTHER -> Color(0xFF607D8B)
    }

object Semantic {
    val positive = Color(0xFF1E9E63)
    val warning = Color(0xFFE08A00)
    val danger = Color(0xFFD23B3B)
}

val TxType.tint: Color
    get() = when (this) {
        TxType.PAYMENT, TxType.REFUND -> Semantic.positive
        TxType.INTEREST, TxType.TAX, TxType.FEE -> Semantic.danger
        TxType.CASH_ADVANCE -> Semantic.warning
        TxType.PURCHASE -> Color.Unspecified
    }

/** Dar (telefon) düzende mi çiziliyor; sayfalar boşluklarını ve sütunlarını buna göre ayarlar. */
val LocalCompact = androidx.compose.runtime.staticCompositionLocalOf { false }
