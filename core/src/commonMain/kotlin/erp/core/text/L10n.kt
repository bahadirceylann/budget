package erp.core.text

/** Arayüz dili. Metinler kodun içinde iki dilde yazılır: [tr]("Türkçe", "English"). */
enum class Language(val code: String, val nativeName: String) {
    TURKISH("tr", "Türkçe"), ENGLISH("en", "English");

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code } ?: TURKISH
    }
}

/** Dilin saklandığı yer: arayüz katmanı gözlemlenebilir bir durumla değiştirir (bkz. [L10n.holder]). */
interface LanguageHolder {
    var value: Language
}

object L10n {
    /**
     * Varsayılan düz değişken; uygulama bunu Compose durumuyla değiştirir: [tr] okuyan her metin dil değişince
     * kendiliğinden yeniden çizilir, arayüz baştan kurulmaz (açık formlar korunur; denetim raporu 3.3).
     */
    var holder: LanguageHolder = object : LanguageHolder { override var value = Language.TURKISH }

    /** Uygulama dili. */
    var language: Language
        get() = holder.value
        set(v) { holder.value = v }
    val english get() = language == Language.ENGLISH
}

/** Açık dile göre metni seçer. */
fun tr(turkish: String, english: String): String = if (L10n.english) english else turkish

/** İngilizce sıra sayısı: 1st, 2nd, 3rd, 11th, 22nd. */
fun ordinal(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suffix"
}

/** Ay adları (kısa ve uzun) açık dilde. */
val monthsShort: List<String> get() = if (L10n.english) listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    else listOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
val monthsLong: List<String> get() = if (L10n.english) listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    else listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
/** Haftanın günleri, Pazartesi'den başlayarak. */
val weekdaysLong: List<String> get() = if (L10n.english) listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    else listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")
val weekdaysShort: List<String> get() = if (L10n.english) listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    else listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz")
val weekdaysMini: List<String> get() = if (L10n.english) listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    else listOf("Pt", "Sa", "Ça", "Pe", "Cu", "Ct", "Pz")

/** Yüzde: Türkçede "%45", İngilizcede "45%". */
fun percentText(value: String): String = if (L10n.english) "$value%" else "%$value"

/** Başlıkları büyük harfe çevirir; Türkçede i → İ, ı → I. */
fun upper(text: String): String = if (L10n.english) text.uppercase() else text.replace('i', 'İ').replace('ı', 'I').uppercase()
