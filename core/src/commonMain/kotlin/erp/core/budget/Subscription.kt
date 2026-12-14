package erp.core.budget

import erp.core.text.tr

import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

@Serializable
enum class SubscriptionCategory(internal val trLabel: String, internal val enLabel: String) {
    VIDEO("Dizi & film", "Video"), MUSIC("Müzik", "Music"), SOFTWARE("Yazılım & yapay zekâ", "Software & AI"), CLOUD("Bulut depolama", "Cloud storage"),
    SHOPPING("Alışveriş üyeliği", "Shopping membership"), GAMING("Oyun", "Gaming"), NEWS("Haber & dergi", "News & magazines"), FITNESS("Spor", "Fitness"),
    PHONE("Telefon & internet", "Phone & internet"), OTHER("Diğer", "Other");

    val label get() = tr(trLabel, enLabel)
}

@Serializable
data class PricePoint(val date: LocalDate, val amount: Money)

@Serializable
data class Subscription(
    val id: String,
    val name: String,
    val amount: Money,
    val currency: Currency = Currency.TRY,
    val cycle: Cycle = Cycle.MONTHLY,
    /** İlk / bilinen yenileme tarihi; sonrakiler döngüden hesaplanır. */
    val renewalAnchor: LocalDate,
    val category: SubscriptionCategory = SubscriptionCategory.OTHER,
    /** Hangi karttan çekiliyor, ör. "Enpara •1234". */
    val paymentMethod: String? = null,
    val active: Boolean = true,
    /** Ekstrede eşleştirmek için açıklama parçası, ör. "YouTube". */
    val matchText: String? = null,
    val priceHistory: List<PricePoint> = emptyList(),
    val note: String = "",
    /** Ücretsiz deneme bitiş tarihi; bu tarihte ücretli döneme geçer. */
    val trialEnd: LocalDate? = null,
) {
    fun nextRenewal(today: LocalDate) = cycle.nextOnOrAfter(renewalAnchor, today)

    /**
     * Bir sonraki tahsil tarihini [date] yapar; sonraki tahsiller de bu güne göre kayar.
     * Başlangıç, eski başlangıçla aynı sayıda dönem geriye taşınır; böylece geçmiş ekstrelerdeki
     * tahsilat kontrolü de aynı günü esas alır.
     */
    fun withNextRenewal(date: LocalDate, today: LocalDate): Subscription = moveOccurrence(nextRenewal(today), date)

    /** [occurrence] tarihindeki tahsili [to] tarihine taşır; dizi bütünüyle kayar. */
    fun moveOccurrence(occurrence: LocalDate, to: LocalDate): Subscription {
        val k = cycle.indexOnOrAfter(renewalAnchor, occurrence)
        // Tek adımda geri gidilir: adım adım gitmek Şubat'ta 30 → 28 kırpmasını sonraki aylara taşır
        var anchor = cycle.nth(to, -k)
        // Gün kırpması (ör. 31 → 30) yüzünden tarih kaydıysa yeni tarihi başlangıç yap
        if (cycle.nth(anchor, k) != to) anchor = to
        return copy(renewalAnchor = anchor)
    }

    /** Aylık karşılığı (kendi para biriminde). */
    val monthlyAmount get() = amount.timesRatio(cycle.perMonth)

    /** İlk kayda göre fiyat değişimi yüzdesi. */
    val priceChangePercent: Double?
        get() {
            val first = priceHistory.firstOrNull()?.amount ?: return null
            if (first.minor == 0L || first == amount) return null
            return (amount.minor - first.minor) * 100.0 / first.minor
        }

    /** Tutar değişince eski fiyatı geçmişe ekler. */
    fun withPrice(newAmount: Money, on: LocalDate): Subscription {
        if (newAmount == amount) return this
        val history = (if (priceHistory.isEmpty()) listOf(PricePoint(renewalAnchor, amount)) else priceHistory) + PricePoint(on, newAmount)
        return copy(amount = newAmount, priceHistory = history)
    }
}
