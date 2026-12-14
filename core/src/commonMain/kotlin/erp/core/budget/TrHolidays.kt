package erp.core.budget

import kotlinx.datetime.LocalDate

/**
 * Türkiye'deki tam gün resmî tatiller (bankalar kapalı). Sabit tarihliler her yıl; dini bayramlar ay takvimine
 * bağlı olduğundan yıl yıl listelenir. Arife (yarım gün) iş günü sayılır. Listede olmayan yıllarda yalnızca sabit
 * tatiller uygulanır; yeni yıllar Diyanet takvimine göre eklenmeli.
 */
object TrHolidays {
    /** (ay, gün): Yılbaşı, 23 Nisan, 1 Mayıs, 19 Mayıs, 15 Temmuz, 30 Ağustos, 29 Ekim. */
    private val fixed = setOf(1 to 1, 4 to 23, 5 to 1, 5 to 19, 7 to 15, 8 to 30, 10 to 29)

    /** Ramazan ve Kurban Bayramı günleri (arife hariç). */
    private val religious: Set<LocalDate> = buildSet {
        fun days(y: Int, m: Int, d: Int, n: Int) {
            var x = LocalDate(y, m, d)
            repeat(n) { add(x); x = LocalDate.fromEpochDays(x.toEpochDays() + 1) }
        }
        days(2025, 3, 30, 3); days(2025, 6, 6, 4)   // Ramazan 30 Mart–1 Nisan, Kurban 6–9 Haziran
        days(2026, 3, 20, 3); days(2026, 5, 27, 4)  // Ramazan 20–22 Mart, Kurban 27–30 Mayıs
    }

    fun isHoliday(d: LocalDate): Boolean = (d.month.ordinal + 1 to d.day) in fixed || d in religious
}
