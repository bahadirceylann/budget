package erp.core.budget

import erp.core.model.Money
import erp.core.text.TrText

/**
 * Tek satırlık serbest girişi çözer: "netflix 229,99", "elektrik 850 tl", "chatgpt 20 usd yıllık".
 * Ad + tutar (+ isteğe bağlı para birimi ve döngü) bulunamazsa null döner.
 */
data class QuickEntry(val name: String, val amount: Money, val currency: Currency, val cycle: Cycle?) {
    companion object {
        private val pattern = Regex("""^(.+?)\s+(\d[\d.,]*)\s*(tl|₺|try|usd|\$|dolar|eur|€|euro)?\s*(haftalık|haftalik|aylık|aylik|yıllık|yillik|3 aylık|3 aylik)?$""", RegexOption.IGNORE_CASE)

        fun parse(text: String): QuickEntry? {
            val m = pattern.find(text.trim()) ?: return null
            val name = m.groupValues[1].trim().takeIf { it.isNotEmpty() } ?: return null
            val amount = parseAmount(m.groupValues[2]) ?: return null
            if (amount.isZero) return null
            val currency = when (m.groupValues[3].lowercase()) {
                "usd", "$", "dolar" -> Currency.USD
                "eur", "€", "euro" -> Currency.EUR
                else -> Currency.TRY
            }
            val cycle = when (TrText.fold(m.groupValues[4])) {
                "HAFTALIK" -> Cycle.WEEKLY
                "AYLIK" -> Cycle.MONTHLY
                "YILLIK" -> Cycle.YEARLY
                "3 AYLIK" -> Cycle.QUARTERLY
                else -> null
            }
            return QuickEntry(name.replaceFirstChar { it.uppercase() }, amount, currency, cycle)
        }

        /** "1.234,56", "1234.56", "229,99", "850" */
        fun parseAmount(s: String): Money? = parseUserAmount(s)
    }
}

/** Fatura adından türünü tahmin eder ("ASKİ su" → Su). */
fun guessBillType(name: String): BillType? {
    val f = " ${TrText.fold(name)} "
    return when {
        listOf("ELEKTRIK", "ENERJISA", "CK ENERJI", "BEDAS", "AYEDAS").any { it in f } -> BillType.ELECTRICITY
        listOf("DOGALGAZ", "DOGAL GAZ", " GAZ ", "IGDAS", "BASKENTGAZ").any { it in f } -> BillType.GAS
        listOf(" SU ", "ASKI", "ISKI", "IZSU").any { it in f } -> BillType.WATER
        listOf("INTERNET", "SUPERONLINE", "TTNET", "TURKNET", "KABLONET", "FIBER").any { it in f } -> BillType.INTERNET
        listOf("TELEFON", "TURKCELL", "VODAFONE", "TURK TELEKOM", " HAT ").any { it in f } -> BillType.PHONE
        " KIRA " in f -> BillType.RENT
        "AIDAT" in f -> BillType.DUES
        else -> null
    }
}

private val TR_GROUPED = Regex("""^\d{1,3}(\.\d{3})+(,\d{1,2})?$""")   // 1.234 / 1.234,56
private val PLAIN = Regex("""^\d*([.,]\d{1,2})?$""")                 // 1234 / 1234,5 / 1234.56 / ,99
/** Elle girilen tutarlarda kabul edilen üst sınır: 10 milyar (kuruş). */
const val MAX_INPUT_MINOR = 1_000_000_000_000L

/**
 * Kullanıcının yazdığı tutar: "1.234,56", "1234.56", "229,99", "850", "₺1.250", "850 TL".
 * "1.234.56" gibi biçimi bozuk girişler (100 kat büyük kayıt olmasın), negatif ve aşırı büyük tutarlar reddedilir.
 */
fun parseUserAmount(s: String): Money? {
    val t = s.trim().replace(" ", "").replace("\u00A0", "").removePrefix("₺").removeSuffix("₺")
        .let { Regex("(?i)(TL|TRY)$").replace(it, "") }
    if (t.isEmpty() || !t.any(Char::isDigit)) return null
    val normalized = when {
        TR_GROUPED.matches(t) -> t.replace(".", "")
        PLAIN.matches(t) -> t.replace('.', ',')
        else -> return null
    }
    return runCatching { Money.parseTr(normalized) }.getOrNull()?.takeIf { !it.isNegative && it.minor <= MAX_INPUT_MINOR }
}
