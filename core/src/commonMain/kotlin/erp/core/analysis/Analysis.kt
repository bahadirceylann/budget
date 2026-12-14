package erp.core.analysis

import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.text.TrText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.roundToLong

/** Faize eklenen vergiler: KKDF %15 + BSMV %15. */
const val INTEREST_TAX_RATE = 0.30

data class PayoffResult(val months: Int, val totalInterest: Money, val totalPaid: Money, val paidOff: Boolean)

object PayoffSimulator {
    private const val MAX_MONTHS = 600

    /**
     * Borcun iki parçası olabilir: alışveriş bakiyesi ve (daha yüksek faizli) nakit avans bakiyesi.
     * [monthlySpend]: her ay karta eklenen ortalama yeni harcama (alışveriş bakiyesine eklenir).
     */
    data class Debt(
        val purchase: Money, val purchaseRatePercent: Double,
        val cash: Money = Money.ZERO, val cashRatePercent: Double = purchaseRatePercent,
        val monthlySpend: Money = Money.ZERO,
    ) {
        val total get() = purchase + cash
    }

    /** Hiç yeni harcama yapılmadan, her ay sabit [payment] ödenirse borç ne zaman biter? */
    fun fixedPayment(balance: Money, monthlyRatePercent: Double, payment: Money): PayoffResult =
        fixedPayment(Debt(balance, monthlyRatePercent), payment)

    fun fixedPayment(debt: Debt, payment: Money): PayoffResult = run(debt) { payment }

    /** Her ay sadece asgari ödeme yapılırsa (asgari = kalan borç × oran, en az 5 TL). */
    fun minimumOnly(balance: Money, monthlyRatePercent: Double, minRatePercent: Double): PayoffResult =
        minimumOnly(Debt(balance, monthlyRatePercent), minRatePercent)

    fun minimumOnly(debt: Debt, minRatePercent: Double): PayoffResult =
        run(debt) { b -> Money(maxOf((b.minor * minRatePercent / 100).roundToLong(), 500L)) }

    /**
     * Ödeme önce yüksek faizli nakit avans bakiyesine, sonra alışveriş bakiyesine sayılır.
     * Her ay ödemeden sonra kalan bakiyeye faiz (+ vergiler) ve o ayın yeni harcaması eklenir.
     * Ödeme sonrası bakiye sıfırlandığı ay borç kapanmış sayılır.
     */
    private inline fun run(d: Debt, payFor: (Money) -> Money): PayoffResult {
        val rp = d.purchaseRatePercent / 100 * (1 + INTEREST_TAX_RATE)
        val rc = d.cashRatePercent / 100 * (1 + INTEREST_TAX_RATE)
        var p = d.purchase.minor
        var c = d.cash.minor
        val spend = d.monthlySpend.minor
        var interest = 0L
        var paid = 0L
        var month = 0
        while (month < MAX_MONTHS) {
            month++
            val cashBefore = c
            val pay = minOf(payFor(Money(p + c)).minor, p + c)
            paid += pay
            val toCash = minOf(pay, c); c -= toCash
            p -= minOf(pay - toCash, p)
            if (p + c <= 0) return PayoffResult(month, Money(interest), Money(paid), paidOff = true)
            val ip = (p * rp).roundToLong()
            val ic = (c * rc).roundToLong()
            // Bitmeyeceği kesinse erken çık. Nakit avans varken ödeme önce onu eritir; ilk aylarda faiz yüksek
            // görünse de avans azalıyorsa ağırlıklı faiz düşer ve borç sonradan kapanabilir (MAX_MONTHS korur).
            val stuck = if (c > 0) c + ic >= cashBefore else pay <= ip + spend
            if (stuck) return PayoffResult(month, Money(interest), Money(paid), paidOff = false)
            p += ip + spend; c += ic
            interest += ip + ic
        }
        return PayoffResult(month, Money(interest), Money(paid), paidOff = false)
    }
}

/**
 * İlk harf büyük, gerisi küçük. Kelimede Türkçe harf varsa Türkçe kurallar (I→ı, İ→i) uygulanır;
 * bankaların ASCII yazdığı adlarda ("ESINTI") I→i kabul edilir.
 */
fun trTitle(word: String): String {
    if (word.isEmpty()) return word
    val turkish = word.any { it in "ÇĞÖŞÜİçğöşüı" }
    val lower = word.map { c -> when (c) { 'I' -> if (turkish) 'ı' else 'i'; 'İ' -> 'i'; else -> c.lowercaseChar() } }.joinToString("")
    val first = when (lower[0]) { 'i' -> 'İ'; 'ı' -> 'I'; else -> lower[0].uppercaseChar() }
    return first + lower.substring(1)
}

/** Ekstredeki ham işyeri adını okunur hale getirir. */
object MerchantNormalizer {
    private val prefixes = listOf("IYZICO/", "IYZICO ", "PAYTR /", "PAYTR/", "PAYCELL/", "HEPSIPAY/", "TAMİ ÖDEME ", "WL *", "GOOGLE *", "S/", "DL ")
    private val tail = Regex("""\s+(ANKARA|İSTANBUL|ISTANBUL|IZMIR|İZMİR|BURSA|LONDON|NİCOSİA)?\s*(TR|TU|GB|CY)$""")
    private val known = linkedMapOf(
        "AMAZON" to "Amazon", "UBER EATS" to "Uber Eats", "UBERRIDE" to "Uber", "APPLE.COM" to "Apple",
        "YOUTUBE" to "YouTube", "GOOGLE*ONE" to "Google One", "GETIR" to "Getir", "TRENDYOL" to "Trendyol",
        "OBILET" to "obilet", "STEAM" to "Steam", "EGO KART" to "EGO Kart", "ODTUCARD" to "ODTÜ Kart",
        "TURKCELL" to "Turkcell", "ISTANBULKART" to "İstanbulkart", "TCDD" to "TCDD", "DOLAP" to "Dolap",
        "BUBILET" to "Bubilet", "HOP SCOOTER" to "Hop Scooter", "BASKENT DOGALGA" to "Başkent Doğalgaz",
        "BASKENTGAZ" to "Başkent Doğalgaz", "IGDAS" to "İGDAŞ", "IZMIRGAZ" to "İzmirgaz", "DOGALGA" to "Doğalgaz",
        "ANKARA SU" to "ASKİ (Su)", "NETFLIX" to "Netflix", "SPOTIFY" to "Spotify", "CLAUDE" to "Claude",
        "ANTHROPIC" to "Claude",
    )

    fun normalize(raw: String): String {
        val folded = TrText.fold(raw)
        known.entries.firstOrNull { TrText.fold(it.key) in folded }?.let { return it.value }
        var s = raw.trim()
        prefixes.forEach { if (s.uppercase().startsWith(it)) s = s.substring(it.length).trim() }
        s = s.replace(tail, "").replace(Regex("""\s+"""), " ").trim()
        return s.split(' ').joinToString(" ") { w -> trTitle(w) }
    }
}

data class PortfolioSummary(
    val totalDebt: Money,
    val totalMinimum: Money,
    val totalInterest: Money,
    val totalTaxes: Money,
    val totalPurchases: Money,
    /** Limiti ve kullanılabilir limiti birlikte bilinen kartların toplamları (oran aynı kart kümesinden hesaplansın diye). */
    val totalLimit: Money,
    val totalAvailable: Money,
    /** Kart ücretleri (aidat, SMS vb.); [CardStatement.costOfCredit] ile aynı kapsam için maliyete dahil. */
    val totalFees: Money = Money.ZERO,
) {
    val costOfCredit get() = totalInterest + totalTaxes + totalFees
    /** Faiz ve vergi her ay tekrarlar; ücretler (çoğu yıllık aidat) 12 ile çarpılmaz. */
    val annualizedCost get() = (totalInterest + totalTaxes) * 12 + totalFees

    /** Limit kullanımı 0–1 arası; limit bilgisi yoksa 0. */
    val limitUsage: Double
        get() = if (totalLimit.minor <= 0) 0.0 else ((totalLimit - totalAvailable).minor.toDouble() / totalLimit.minor).coerceIn(0.0, 1.0)
}

/** Her kartın yalnızca en son ekstresini alır. */
fun List<CardStatement>.latestPerCard(): List<CardStatement> =
    groupBy { it.bank to it.cardLast4 }.values.map { list -> list.maxBy { it.statementDate } }
        .sortedBy { it.dueDate }

fun List<CardStatement>.summary(): PortfolioSummary = PortfolioSummary(
    totalDebt = map { it.totalDebt }.sum(),
    totalMinimum = map { it.minimumPayment }.sum(),
    totalInterest = map { it.interest }.sum(),
    totalTaxes = map { it.taxes }.sum(),
    totalPurchases = map { it.purchases + it.refunds }.sum(),
    totalLimit = withBothLimits().map { it.creditLimit!! }.sum(),
    totalAvailable = withBothLimits().map { it.availableLimit!! }.sum(),
    totalFees = map { it.fees }.sum(),
)

private fun List<CardStatement>.withBothLimits() = filter { it.creditLimit != null && it.availableLimit != null && it.creditLimit.minor > 0 }

data class CategorySpend(val name: String, val amount: Money, val count: Int)

/** Harcamaları işyerine göre toplar (iadeler düşülür). */
fun List<StatementTransaction>.byMerchant(): List<CategorySpend> =
    filter { it.type == TxType.PURCHASE || it.type == TxType.REFUND }
        .groupBy { MerchantNormalizer.normalize(it.description) }
        .map { (k, v) -> CategorySpend(k, v.map { it.amount }.sum(), v.count { it.type == TxType.PURCHASE }) }
        .filter { it.amount.minor > 0 }
        .sortedByDescending { it.amount }

fun daysBetween(from: LocalDate, to: LocalDate) = from.daysUntil(to)
