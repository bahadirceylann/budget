package erp.core.budget

import erp.core.text.tr

import erp.core.model.Money
import erp.core.model.sum
import erp.core.text.TrText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

@Serializable
enum class GoalCategory(private val trLabel: String, private val enLabel: String) {
    FURNITURE("Mobilya & ev", "Furniture & home"), ELECTRONICS("Elektronik", "Electronics"), HEALTH("Sağlık", "Health"), VEHICLE("Araç", "Vehicle"), TRAVEL("Tatil", "Holiday"),
    EDUCATION("Eğitim", "Education"), CLOTHING("Giyim", "Clothing"), GIFT("Hediye & özel gün", "Gifts & occasions"), OTHER("Diğer", "Other");

    val label get() = tr(trLabel, enLabel)
}

@Serializable
enum class GoalPriority(private val trLabel: String, private val enLabel: String) { HIGH("Öncelikli", "High"), NORMAL("Normal", "Normal"), LOW("Bir gün", "Someday");

    val label get() = tr(trLabel, enLabel)
}

@Serializable
enum class GoalStatus(private val trLabel: String, private val enLabel: String) { PLANNED("Planlanan", "Planned"), BOUGHT("Alındı", "Bought"), DROPPED("Vazgeçildi", "Dropped");

    val label get() = tr(trLabel, enLabel)
}

/** Hedef için kenara konan (pozitif) ya da geri alınan (negatif) para. */
@Serializable
data class GoalDeposit(val date: LocalDate, val amount: Money)

/**
 * Satın alma hedefi / planlı büyük harcama (koltuk takımı, bilgisayar, diş tedavisi…).
 * Plan iki yoldan biriyle yapılır: [targetDate] verilirse her ay ne kadar ayrılması gerektiği hesaplanır;
 * verilmezse [monthlySaving] ile ne zaman alınabileceği bulunur. [installments] > 1 ise birikimin
 * üzerinde kalan kısım hedef tarihte kartla taksitlendirilecek demektir.
 */
@Serializable
data class PurchaseGoal(
    val id: String,
    val name: String,
    val price: Money,
    val category: GoalCategory = GoalCategory.OTHER,
    val targetDate: LocalDate? = null,
    val priority: GoalPriority = GoalPriority.NORMAL,
    val installments: Int = 1,
    val monthlySaving: Money? = null,
    val deposits: List<GoalDeposit> = emptyList(),
    val status: GoalStatus = GoalStatus.PLANNED,
    val doneDate: LocalDate? = null,
    /** Alındıysa gerçekte ödenen tutar. */
    val paidAmount: Money? = null,
    val note: String = "",
    val createdAt: LocalDate,
) {
    val saved get() = deposits.map { it.amount }.sum()
    val remaining get() = (price - saved).let { if (it.isNegative) Money.ZERO else it }
    val progress get() = if (price.minor <= 0) 1f else (saved.minor.toFloat() / price.minor).coerceIn(0f, 1f)
    val isOpen get() = status == GoalStatus.PLANNED
    val usesInstallments get() = installments > 1

    /** Taksitlendirilecek kısmın aylık taksiti (birikim peşinat sayılır). */
    val installmentAmount: Money? get() = if (usesInstallments) Money(ceilDiv(remaining.minor, installments.toLong())) else null
}

private fun ceilDiv(a: Long, b: Long) = if (a <= 0) 0 else (a + b - 1) / b

object GoalPlanner {
    private fun monthIndex(d: LocalDate) = d.year * 12 + d.month.ordinal

    /** [from] ayından [to] ayına kadar kalan ay sayısı; [to] ayı dahil değil, en az 1. */
    fun monthsBetween(from: LocalDate, to: LocalDate) = (monthIndex(to) - monthIndex(from)).coerceAtLeast(1)

    /**
     * Bu aydan itibaren her ay ayrılması gereken tutar. Taksitli alımda yalnızca hedef tarihe kadar
     * birikim yapılmaz: ayırma gerekmez, yük taksit aylarına düşer. Tarih ve aylık tutar yoksa null.
     */
    fun monthlyNeed(g: PurchaseGoal, today: LocalDate): Money? {
        if (!g.isOpen || g.remaining.isZero) return Money.ZERO.takeIf { g.isOpen }
        if (g.usesInstallments) return Money.ZERO
        val target = g.targetDate ?: return g.monthlySaving
        val start = BudgetPlanner.firstOfMonth(today)
        // Bu ay yapılan birikim bu ayın payından düşülür (ileriki aylara yazılanlar değil)
        val nextStart = start.plus(DatePeriod(months = 1))
        val thisMonth = g.deposits.filter { it.date >= start && it.date < nextStart }.map { it.amount }.sum()
        val remainingAtStart = (g.price - g.saved + thisMonth).let { if (it.isNegative) Money.ZERO else it }
        val perMonth = Money(ceilDiv(remainingAtStart.minor, monthsBetween(today, target).toLong()))
        return perMonth
    }

    /** Hedef tarih yoksa aylık birikimle ulaşılacak ay; tarih varsa o tarih. */
    fun eta(g: PurchaseGoal, today: LocalDate): LocalDate? {
        g.targetDate?.let { return it }
        val m = g.monthlySaving?.takeIf { it.minor > 0 } ?: return null
        val months = ceilDiv(g.remaining.minor, m.minor).toInt()
        return BudgetPlanner.firstOfMonth(today).plus(DatePeriod(months = months))
    }

    /** Hedef tarihine yetişmek için gereken aylık tutar, girilen aylık birikimden fazlaysa true. */
    fun behind(g: PurchaseGoal, today: LocalDate): Boolean {
        val target = g.targetDate ?: return false
        val m = g.monthlySaving ?: return false
        if (g.usesInstallments) return false
        if (target < today) return !g.remaining.isZero
        return (monthlyNeed(g, today) ?: Money.ZERO) > m
    }

    /**
     * [month] ayında hedefler için bütçeden ayrılacak tutar.
     * Geçmiş aylar: o ay gerçekten ayrılan (birikimler). Bu ay: planlanan pay ile ayrılanın büyüğü.
     * Gelecek aylar: plan (birikim payı + taksit ayına denk gelen taksitler).
     */
    fun forMonth(goals: List<PurchaseGoal>, month: LocalDate, today: LocalDate): Money {
        val m = monthIndex(month)
        val now = monthIndex(today)
        return goals.map { g ->
            val deposited = g.deposits.filter { monthIndex(it.date) == m }.map { it.amount }.sum()
            if (m < now) return@map deposited
            val installment = installmentFor(g, m, now)
            val saving = if (!g.isOpen) Money.ZERO else {
                val need = monthlyNeed(g, today) ?: Money.ZERO
                // Hedef tarihi bu aysa ya da geçtiyse kalan tutar bu aya düşer (monthlyNeed de en az 1 ay sayar);
                // yoksa bu ayın payı 0 görünür ve bütçede olmayan bir boşluk açılırdı.
                val endM = g.targetDate?.let { maxOf(monthIndex(it), now + 1) } ?: eta(g, today)?.let(::monthIndex) ?: Int.MAX_VALUE
                if (m < endM) need else Money.ZERO
            }
            if (m == now) maxOf(saving, deposited) + installment else saving + installment
        }.sum()
    }

    /**
     * Taksitli hedefin [m] ayındaki taksiti. Planlanan alımda taksitler hedef tarihin ayından başlar; tarih yoksa
     * alım ayı bilinmez, plana girmez ("alındığı aydan başlar"). Alındıktan sonra taksitler alım ayından sürer,
     * ödenen tutar üzerinden; ancak içinde bulunulan ay ve öncesi sayılmaz, onları kart ekstresindeki taksit
     * satırları zaten bütçeye katar (çift sayım olmasın). Vazgeçilen hedefin taksiti yoktur.
     */
    private fun installmentFor(g: PurchaseGoal, m: Int, now: Int): Money {
        if (!g.usesInstallments) return Money.ZERO
        val (startM, amount) = when (g.status) {
            GoalStatus.PLANNED -> (g.targetDate ?: return Money.ZERO).let(::monthIndex) to (g.installmentAmount ?: return Money.ZERO)
            GoalStatus.BOUGHT -> {
                if (m <= now) return Money.ZERO
                val bought = g.doneDate ?: g.targetDate ?: return Money.ZERO
                val financed = ((g.paidAmount ?: g.price) - g.saved).let { if (it.isNegative) Money.ZERO else it }
                monthIndex(bought) to Money(ceilDiv(financed.minor, g.installments.toLong()))
            }
            else -> return Money.ZERO
        }
        return if (m >= startM && m < startM + g.installments) amount else Money.ZERO
    }

    /** Açık hedefler: önce öncelik, sonra tarih. */
    fun sorted(goals: List<PurchaseGoal>, today: LocalDate) = goals.sortedWith(
        compareBy<PurchaseGoal>({ !it.isOpen }, { it.priority.ordinal }, { eta(it, today) ?: LocalDate(9999, 1, 1) }, { it.name })
    )

    private val months = listOf("ocak", "subat", "mart", "nisan", "mayis", "haziran", "temmuz", "agustos", "eylul", "ekim", "kasim", "aralik")

    /**
     * Hızlı ekleme: "Koltuk takımı 45.000 haziran", "Laptop 60000 6 ay", "Diş tedavisi 12.500".
     * Sonda ay adı varsa o ayın sonu (geçtiyse gelecek yıl), "N ay" varsa N ay sonrası hedef tarih olur.
     */
    fun parseQuick(text: String, today: LocalDate): Pair<QuickEntry, LocalDate?>? {
        val words = text.trim().split(Regex("\\s+")).toMutableList()
        var target: LocalDate? = null
        val last = words.lastOrNull()?.let(TrText::fold)?.lowercase()
        if (last != null && last in months && words.size >= 3) {
            val mi = months.indexOf(last) + 1
            val year = if (mi < today.month.ordinal + 1) today.year + 1 else today.year
            target = CardSchedule.dayOf(year, mi, 31)
            words.removeAt(words.lastIndex)
        } else if (words.size >= 4 && last == "ay" && words[words.lastIndex - 1].toIntOrNull() != null) {
            val n = words[words.lastIndex - 1].toInt()
            if (n !in 1..240) return null   // "999999 ay" tarih taşması yaratmasın
            target = today.plus(DatePeriod(months = n))
            words.removeAt(words.lastIndex); words.removeAt(words.lastIndex)
        }
        val e = QuickEntry.parse(words.joinToString(" ")) ?: return null
        return e to target
    }

    /** Ada göre kategori tahmini. */
    fun guessCategory(name: String): GoalCategory {
        val n = TrText.fold(name).lowercase()
        val words = n.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        // Tek kelimeler kelime başına göre, boşluklu ifadeler metin içinde aranır
        // "=" ile başlayan anahtar tam kelime ister: "dis" (diş) "disk"i yakalamasın
        fun has(vararg w: String) = w.any { k ->
            when {
                k.startsWith("=") -> words.any { it == k.drop(1) }
                ' ' in k -> k in n
                else -> words.any { it.startsWith(k) }
            }
        }
        return when {
            has("tatil", "otel", "ucak", "seyahat", "yurt disi", "vize") -> GoalCategory.TRAVEL
            has("koltuk", "masa", "sandalye", "dolap", "yatak", "hali", "mobilya", "kanepe", "beyaz esya", "buzdolab", "camasir", "bulasik", "perde", "lamba") -> GoalCategory.FURNITURE
            has("bilgisayar", "laptop", "macbook", "telefon", "iphone", "tablet", "ipad", "monitor", "kulaklik", "televizyon", "tv", "kamera", "playstation", "konsol") -> GoalCategory.ELECTRONICS
            has("=dis", "disci", "dis hekim", "gozluk", "lens", "tedavi", "ameliyat", "doktor", "saglik", "check", "implant", "fizyo") -> GoalCategory.HEALTH
            has("araba", "arac", "lastik", "motor", "bisiklet", "kasko", "muayene") -> GoalCategory.VEHICLE
            has("kurs", "egitim", "okul", "sertifika", "kitap", "ders") -> GoalCategory.EDUCATION
            has("mont", "ayakkabi", "kaban", "elbise", "takim") -> GoalCategory.CLOTHING
            has("hediye", "dogum gunu", "yildonumu", "dugun", "nisan") -> GoalCategory.GIFT
            else -> GoalCategory.OTHER
        }
    }
}
