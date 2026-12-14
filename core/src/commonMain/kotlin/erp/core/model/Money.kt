package erp.core.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.math.abs

/**
 * Para tutarı, kuruş cinsinden tam sayı olarak tutulur.
 * Kayan noktalı sayı kullanılmaz; böylece yuvarlama hatası oluşmaz.
 */
@Serializable
@JvmInline
value class Money(val minor: Long) : Comparable<Money> {
    operator fun plus(other: Money) = Money(minor + other.minor)
    operator fun minus(other: Money) = Money(minor - other.minor)
    operator fun unaryMinus() = Money(-minor)
    operator fun times(factor: Int) = Money(minor * factor)
    override fun compareTo(other: Money) = minor.compareTo(other.minor)

    val isNegative get() = minor < 0
    val isZero get() = minor == 0L
    fun abs() = Money(abs(minor))

    /** Türkçe biçim: 1.234,56 */
    fun format(withSymbol: Boolean = true): String {
        val sign = if (minor < 0) "-" else ""
        val a = abs(minor)
        val whole = (a / 100).toString().reversed().chunked(3).joinToString(".").reversed()
        val frac = (a % 100).toString().padStart(2, '0')
        return "$sign$whole,$frac" + if (withSymbol) " TL" else ""
    }

    override fun toString() = format()

    companion object {
        val ZERO = Money(0)
        /** Ayrıştırmada kabul edilen en büyük tam kısım (Long taşmasın). */
        private const val MAX_WHOLE = Long.MAX_VALUE / 100 - 1

        /** "1.234,56", "-8.985,40", ",99" gibi Türkçe biçimli tutarları çözer. */
        fun parseTr(text: String): Money {
            val t = text.trim().replace(" ", "")
            val negative = t.startsWith("-")
            val body = t.removePrefix("-").removePrefix("+").replace(".", "")
            val parts = body.split(',')
            if (parts.size > 2) throw NumberFormatException("Geçersiz tutar: $text")
            val whole = parts[0].ifEmpty { "0" }.toLong()
            if (whole > MAX_WHOLE) throw NumberFormatException("Tutar çok büyük: $text")
            val fracText = parts.getOrNull(1).orEmpty()
            if (fracText.any { !it.isDigit() }) throw NumberFormatException("Geçersiz tutar: $text")
            // İki haneden uzun kesir kırpılmaz, yuvarlanır (0,005 → 0,01)
            val frac = fracText.padEnd(2, '0').take(2).toLong() + if ((fracText.getOrNull(2)?.digitToInt() ?: 0) >= 5) 1 else 0
            val v = whole * 100 + frac
            return Money(if (negative) -v else v)
        }

        /** "1,384.61" gibi İngilizce biçimli tutarları çözer. */
        fun parseEn(text: String): Money = parseTr(text.replace(",", "").replace('.', ','))

        fun sum(items: Iterable<Money>) = Money(items.sumOf { it.minor })
    }
}

fun Iterable<Money>.sum() = Money.sum(this)
