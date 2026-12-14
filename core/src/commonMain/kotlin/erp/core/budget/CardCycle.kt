package erp.core.budget

import erp.core.model.CardStatement
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/**
 * Kartın hesap kesim günü ve son ödeme günü (ayın kaçı). Kullanıcı bankadan kesim tarihini
 * değiştirdiğinde ya da banka sonraki tarihleri ekstrede vermediğinde ileriki dönemler buna göre hesaplanır.
 */
@Serializable
data class CardCycle(val cutDay: Int, val dueDay: Int) {
    init { require(cutDay in 1..31 && dueDay in 1..31) { "Gün 1–31 arasında olmalı" } }
}

/** Bir dönemin hesap kesim ve son ödeme tarihleri. */
data class CyclePoint(val cut: LocalDate, val due: LocalDate)

object CardSchedule {
    private fun monthLength(y: Int, m: Int): Int {
        val first = LocalDate(y, m, 1)
        return first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).day
    }

    /** Ayın [day]. günü; ay o kadar uzun değilse son günü (ör. 31 → Şubat'ta 28/29). */
    fun dayOf(year: Int, month: Int, day: Int) = LocalDate(year, month, day.coerceAtMost(monthLength(year, month)))

    /** [after]'dan sonraki (ondan büyük) ilk "ayın [day]. günü". */
    fun nextDay(after: LocalDate, day: Int): LocalDate {
        val same = dayOf(after.year, after.month.ordinal + 1, day)
        if (same > after) return same
        val n = LocalDate(after.year, after.month, 1).plus(DatePeriod(months = 1))
        return dayOf(n.year, n.month.ordinal + 1, day)
    }

    /** Hafta sonuna ya da resmî tatile ([TrHolidays]) denk gelen son ödeme bankalarda ilk iş gününe kayar. */
    fun shiftToWeekday(d: LocalDate): LocalDate {
        var x = d
        while (x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY || TrHolidays.isHoliday(x)) x = x.plus(DatePeriod(days = 1))
        return x
    }

    /** Kesimden sonraki ilk [dueDay], gerekirse hafta içine kaydırılmış. */
    fun dueAfter(cut: LocalDate, dueDay: Int) = shiftToWeekday(nextDay(cut, dueDay))

    /** Tek ekstreden çıkarılan döngü. Geçmiş ekstreler varsa [derive] (liste) daha doğrudur. */
    fun derive(st: CardStatement) = derive(listOf(st))

    /**
     * Kartın ekstrelerinden asıl (nominal) kesim ve son ödeme günleri. Ekstredeki tarihler kırpılmış
     * (31 → Şubat'ta 28) ya da hafta sonundan kaydırılmış (Pazar 20 → Pazartesi 21) olabilir; bunlar
     * sonraki dönemlere taşınmasın diye düzeltilir. Önce bankanın verdiği bir sonraki tarihlere bakılır
     * (en güncel bilgi odur); yoksa son ekstre, kendinden hemen önceki dönemle karşılaştırılır. Böylece
     * bankadan gerçekten değiştirilmiş bir gün, birkaç ay önceki eski günle "düzeltilmez".
     */
    fun derive(history: List<CardStatement>): CardCycle {
        require(history.isNotEmpty()) { "CardSchedule.derive: kartın en az bir ekstresi olmalı" }
        val recent = history.sortedByDescending { it.statementDate }.take(12)
        val latest = recent.first()
        val previous = recent.getOrNull(1)
        val nextCut = latest.nextStatementDate?.takeIf { it > latest.statementDate }
        val nextDue = latest.nextDueDate?.takeIf { nextCut != null && it > nextCut }
        return CardCycle(
            cutDay = cutDay(latest.statementDate, nextCut, previous?.statementDate),
            dueDay = dueDay(latest.dueDate, nextDue, previous?.dueDate),
        )
    }

    private fun isMonthEnd(d: LocalDate) = d.day == monthLength(d.year, d.month.ordinal + 1)

    /**
     * Bankanın verdiği sonraki tarih en güncel bilgidir; ay sonuysa (ör. 28 Şubat) kırpılmış olabilir,
     * o zaman son ekstrenin daha geç günü geçerlidir.
     */
    private fun fromBank(next: LocalDate, current: Int): Int = if (isMonthEnd(next)) maxOf(next.day, current) else next.day

    /** Ayın son günü değilse gün kesindir; ay sonuysa kısa ay yüzünden kırpılmış olabilir. */
    private fun cutDay(cut: LocalDate, bankNext: LocalDate?, previous: LocalDate?): Int {
        if (bankNext != null) return fromBank(bankNext, cut.day)
        if (!isMonthEnd(cut)) return cut.day
        // Bir önceki dönem daha geç bir gündeyse bu ay kırpılmıştır; değilse gün gerçekten değişmiştir
        return previous?.day?.takeIf { it > cut.day } ?: cut.day
    }

    private fun dueDay(due: LocalDate, bankNext: LocalDate?, previous: LocalDate?): Int {
        var nominal = due
        if (due.dayOfWeek == DayOfWeek.MONDAY && previous != null && previous.day != due.day) {
            // Pazartesi, Cumartesi ya da Pazar'dan kaymış olabilir: bir önceki dönemin günü bunu doğrular
            listOf(1, 2).map { due.plus(DatePeriod(days = -it)) }.firstOrNull { it.day == previous.day }?.let { nominal = it }
        }
        if (bankNext != null) {
            // Bankanın verdiği sonraki son ödeme günü Pazartesi değilse kaydırılmamıştır. Pazartesi ise hafta sonundan
            // kaymış olabilir: bilinen gün o hafta sonuna düşüyorsa o, düşmüyorsa (gün değişmiş) bankanınki geçerli
            if (bankNext.dayOfWeek != DayOfWeek.MONDAY) return fromBank(bankNext, nominal.day)
            val weekend = listOf(1, 2).map { bankNext.plus(DatePeriod(days = -it)).day }
            return if (nominal.day in weekend) nominal.day else fromBank(bankNext, nominal.day)
        }
        return cutDay(nominal, null, previous)
    }

    /**
     * [latest] ekstresinden sonraki dönemler, [until] tarihine kadar (kesimi [until]'den sonra olan ilk dönem dahil,
     * böylece son ödemesi aralığa düşen dönem kaçmaz).
     * [override] yoksa: banka bir sonraki tarihleri verdiyse ilk dönem onlarla, sonrakiler ekstrenin günleriyle hesaplanır.
     */
    fun upcoming(latest: CardStatement, override: CardCycle?, until: LocalDate, history: List<CardStatement> = listOf(latest)): List<CyclePoint> {
        val cycle = override ?: derive(history.ifEmpty { listOf(latest) })
        val out = mutableListOf<CyclePoint>()
        var cut = latest.statementDate
        var first = true
        while (out.size < 1200) {
            val bankNext = latest.nextStatementDate
            val point = if (first && override == null && bankNext != null && bankNext > latest.statementDate)
                CyclePoint(bankNext, latest.nextDueDate?.takeIf { it > bankNext } ?: dueAfter(bankNext, cycle.dueDay))
            else nextDay(cut, cycle.cutDay).let { CyclePoint(it, dueAfter(it, cycle.dueDay)) }
            first = false
            out += point
            cut = point.cut
            if (point.cut > until) break
        }
        return out
    }

    /** [today] ya da sonrasındaki ilk son ödeme tarihi (güncel ekstreninki geçtiyse sonraki dönemin). */
    fun nextDue(latest: CardStatement, override: CardCycle?, today: LocalDate, history: List<CardStatement> = listOf(latest)): LocalDate =
        if (latest.dueDate >= today) latest.dueDate
        else upcoming(latest, override, today.plus(DatePeriod(months = 2)), history).first { it.due >= today }.due

    /** Bugünden sonraki ilk hesap kesim tarihi. */
    fun nextCut(latest: CardStatement, override: CardCycle?, today: LocalDate, history: List<CardStatement> = listOf(latest)): LocalDate =
        upcoming(latest, override, today.plus(DatePeriod(months = 2)), history).first { it.cut >= today }.cut
}
