package erp.core.text

import kotlinx.datetime.LocalDate

object TrText {
    /** Bir satırdaki tutar: 1.234,56 / 15,00 / -8.985,40 */
    const val AMOUNT = """-?\d{1,3}(?:\.\d{3})*,\d{2}"""

    private val MONTHS = listOf(
        "OCAK", "SUBAT", "MART", "NISAN", "MAYIS", "HAZIRAN",
        "TEMMUZ", "AGUSTOS", "EYLUL", "EKIM", "KASIM", "ARALIK",
    )

    /**
     * Karşılaştırma için metni sadeleştirir: Türkçe büyük harfe çevirir,
     * Türkçe karakterleri ASCII karşılığına indirir, bozuk kodlamaları düzeltir.
     */
    fun fold(s: String): String {
        val fixed = s.replace("Ä°", "İ").replace("Ä±", "ı")
        val sb = StringBuilder(fixed.length)
        for (c in fixed) {
            sb.append(
                when (c) {
                    'ı', 'I', 'i', 'İ' -> 'I'
                    'ş', 'Ş' -> 'S'
                    'ğ', 'Ğ' -> 'G'
                    'ü', 'Ü' -> 'U'
                    'ö', 'Ö' -> 'O'
                    'ç', 'Ç' -> 'C'
                    else -> c.uppercaseChar()
                }
            )
        }
        return sb.toString()
    }

    /**
     * Biçimi belli olmayan tutar: "1.234,56" (Türkçe), "1,234.56" (İngilizce), "350.94", "15,00", "1234".
     * Son ayırıcıdan sonra 1–2 hane varsa o ondalık ayırıcıdır; 3 hane varsa binlik.
     */
    fun parseLooseAmount(s: String): erp.core.model.Money {
        val t = s.trim().removePrefix("+")
        val neg = t.startsWith("-")
        val u = t.removePrefix("-").replace(" ", "")
        val lastComma = u.lastIndexOf(','); val lastDot = u.lastIndexOf('.')
        val sep = maxOf(lastComma, lastDot)
        val m = when {
            sep < 0 -> erp.core.model.Money.parseTr(u)
            u.length - sep - 1 in 1..2 -> if (sep == lastDot) erp.core.model.Money.parseEn(u) else erp.core.model.Money.parseTr(u)
            else -> erp.core.model.Money.parseTr(u.replace(".", "").replace(",", ""))
        }
        return if (neg) -m else m
    }

    /** "10/11/2026" veya "10.11.2026" */
    fun parseNumericDate(s: String): LocalDate {
        val (d, m, y) = s.split('/', '.').map { it.trim().toInt() }
        return LocalDate(y, m, d)
    }

    /** "04 Kasım 2026" */
    fun parseTextDate(day: String, month: String, year: String): LocalDate {
        val idx = MONTHS.indexOf(fold(month))
        require(idx >= 0) { "Bilinmeyen ay: $month" }
        return LocalDate(year.toInt(), idx + 1, day.toInt())
    }

    const val MONTH_NAMES = "Ocak|Şubat|Mart|Nisan|Mayıs|Haziran|Temmuz|Ağustos|Eylül|Ekim|Kasım|Aralık"

    fun parsePercent(s: String): Double {
        val t = s.trim().removePrefix("%").trim()
        // Virgül varsa ondalık virgüldür ("1.234,5"); yalnız nokta varsa ondalık noktadır ("3.25" = %3,25, %325 değil)
        return if (',' in t) t.replace(".", "").replace(',', '.').toDouble() else t.toDouble()
    }

    /** Birden fazla boşluğu teke indirir. */
    fun squash(s: String) = s.replace(Regex("""[ \t]+"""), " ").trim()

    /** Sayıya uygun iyelik/belirtme eki: 1→"1'i", 2→"2'si", 6→"6'sı", 10→"10'u", 20→"20'si", 40→"40'ı". */
    fun possessive(n: Int): String = "$n'${possessiveSuffix(kotlin.math.abs(n))}"

    /** Ondalıklı ya da tam sayı metnine uygun ek: "3,7"→"3,7'si", "3,25"→"3,25'i", "40"→"40'ı". */
    fun possessive(numText: String): String {
        val tail = numText.substringAfterLast(',').filter(Char::isDigit).toIntOrNull() ?: 0
        return "$numText'${possessiveSuffix(tail)}"
    }

    private fun possessiveSuffix(a: Int): String = when {
        a % 10 != 0 -> when (a % 10) {
            1, 5, 8 -> "i"
            2, 7 -> "si"
            3, 4 -> "ü"
            6 -> "sı"
            else -> "u" // 9
        }
        a % 100 != 0 -> when ((a % 100) / 10) {
            1, 3 -> "u"
            2, 5 -> "si"
            4, 6, 9 -> "ı"
            else -> "i" // 70, 80
        }
        a == 0 -> "ı"
        a % 1000 != 0 -> "ü" // 100
        else -> "i" // 1000+
    }

    /** Kişi adına uygun yönelme eki: "Ali"→"Ali'ye", "Çağrı"→"Çağrı'ya", "Ahmet"→"Ahmet'e", "Bahadır"→"Bahadır'a". */
    fun dative(name: String): String {
        val t = name.trim()
        if (t.isEmpty()) return t
        val backVowels = "aıouAIOU"
        val allVowels = "aeıioöuüAEIİOÖUÜ"
        val lastVowel = t.lastOrNull { it in allVowels }
        val back = lastVowel != null && lastVowel in backVowels
        val endsWithVowel = t.last() in allVowels
        val suffix = (if (endsWithVowel) "y" else "") + (if (back) "a" else "e")
        return "$t'$suffix"
    }
}
