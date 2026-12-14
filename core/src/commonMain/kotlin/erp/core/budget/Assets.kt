package erp.core.budget

import erp.core.model.Money
import erp.core.model.sum
import erp.core.text.tr
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

// ------------------------------------------------------------------ Hesaplar

@Serializable
enum class AccountKind(private val trLabel: String, private val enLabel: String, val liquid: Boolean) {
    CHECKING("Vadesiz", "Current account", true),
    DEPOSIT("Vadeli", "Time deposit", true),
    SAVINGS("Birikim", "Savings", true),
    INVESTMENT("Yatırım hesabı", "Investment account", false),
    OTHER("Diğer", "Other", false);

    val label get() = tr(trLabel, enLabel)
}

/** Banka hesabı. Uygulama bankaya bağlanmaz: bakiye elle güncellenir, [updatedAt] ne kadar eski olduğunu gösterir. */
@Serializable
data class BankAccount(
    val id: String,
    val name: String,
    val bank: String = "",
    val kind: AccountKind = AccountKind.CHECKING,
    val currency: Currency = Currency.TRY,
    /** Hesabın kendi para biriminde bakiye (altın için gram × 100). */
    val balance: Money,
    val updatedAt: LocalDate,
    val note: String = "",
)

// ------------------------------------------------------------------ Yatırımlar

@Serializable
enum class HoldingKind(private val trLabel: String, private val enLabel: String) {
    STOCK("Hisse", "Stock"), FUND("Fon", "Fund"), GOLD("Altın", "Gold"), FX("Döviz", "Foreign currency"),
    CRYPTO("Kripto", "Crypto"), BOND("Tahvil / bono", "Bond"), OTHER("Diğer", "Other");

    val label get() = tr(trLabel, enLabel)
}

/** Yatırım: adet × birim fiyat (TL). Fiyat elle güncellenir. */
@Serializable
data class Holding(
    val id: String,
    val name: String,
    val kind: HoldingKind = HoldingKind.STOCK,
    val quantity: Double,
    /** Toplam alış maliyeti (TL). */
    val cost: Money,
    /** Güncel birim fiyat (TL). */
    val price: Money,
    val updatedAt: LocalDate,
    /** Hangi yatırım hesabında durduğu (isteğe bağlı). */
    val accountId: String? = null,
    val note: String = "",
) {
    val value get() = Money((price.minor * quantity).roundToLong())
    val profit get() = value - cost
    val profitRatio get() = if (cost.minor == 0L) 0.0 else profit.minor.toDouble() / cost.minor
}

// ------------------------------------------------------------------ Nakit

@Serializable
enum class CashKind { SPEND, IN, ADJUST }

/** Cüzdan hareketi. [amount] her zaman pozitif; yönü [kind] belirler (ADJUST için işaretli fark). */
@Serializable
data class CashEntry(
    val id: String,
    val date: LocalDate,
    val kind: CashKind,
    val amount: Money,
    val note: String = "",
    /** Harcamaysa bütçe ve istatistikte hangi kategoriye sayılacağı. */
    val category: SpendCategory? = null,
) {
    /** Cüzdan bakiyesine etkisi. */
    val effect get() = when (kind) { CashKind.SPEND -> -amount; CashKind.IN -> amount; CashKind.ADJUST -> amount }
}

// ------------------------------------------------------------------ Satılacaklar

@Serializable
enum class SaleStatus(private val trLabel: String, private val enLabel: String) {
    TO_LIST("Satılacak", "To list"), LISTED("İlanda", "Listed"), SOLD("Satıldı", "Sold");

    val label get() = tr(trLabel, enLabel)
}

@Serializable
data class SaleItem(
    val id: String,
    val name: String,
    /** Beklenen satış fiyatı. */
    val expected: Money,
    /** Kabul edilecek en düşük fiyat. */
    val minimum: Money? = null,
    /** Nerede ilanda: Sahibinden, Dolap… */
    val where: String = "",
    val status: SaleStatus = SaleStatus.TO_LIST,
    val addedAt: LocalDate,
    val soldAt: LocalDate? = null,
    val soldPrice: Money? = null,
    /** Satış parası bu satın alma hedefine gider. */
    val goalId: String? = null,
    val note: String = "",
)

// ------------------------------------------------------------------ Alışveriş listesi

@Serializable
data class ShoppingItem(
    val id: String,
    val name: String,
    val quantity: String = "",
    /** Tahmini fiyat (isteğe bağlı). */
    val price: Money? = null,
    val done: Boolean = false,
)

// ------------------------------------------------------------------ Net varlık

/** Ay sonu net varlık kaydı ("2026-12"). */
@Serializable
data class NetWorthSnapshot(val month: String, val assets: Money, val debts: Money) {
    val net get() = assets - debts
}

/** Varlık toplamları; dövizler kullanıcının girdiği kurla TL'ye çevrilir (kur yoksa sayılmaz). */
data class NetWorth(
    val accounts: Money,
    val liquid: Money,
    val investments: Money,
    val cash: Money,
    val forSale: Money,
    val cardDebt: Money,
    /** Kuru girilmediği için toplama katılamayan para birimleri. */
    val missingRates: Set<Currency>,
) {
    val assets get() = accounts + investments + cash + forSale
    val net get() = assets - cardDebt
}

object AssetPlanner {
    fun cashBalance(d: UserData) = d.cash.map { it.effect }.sum()

    fun netWorth(d: UserData, cardDebt: Money, fx: (Money, Currency) -> Money?): NetWorth {
        val missing = mutableSetOf<Currency>()
        fun inTry(a: BankAccount) = fx(a.balance, a.currency) ?: run { missing += a.currency; Money.ZERO }
        // Yatırım hesabının bakiyesi, içindeki yatırımlardan ayrı nakit olarak sayılır
        val accounts = d.accounts.map(::inTry).sum()
        val liquid = d.accounts.filter { it.kind.liquid }.map(::inTry).sum()
        return NetWorth(
            accounts = accounts, liquid = liquid,
            investments = d.holdings.map { it.value }.sum(),
            cash = cashBalance(d),
            forSale = d.sales.filter { it.status != SaleStatus.SOLD }.map { it.expected }.sum(),
            cardDebt = cardDebt, missingRates = missing,
        )
    }

    /** Nakit ve likit hesapların kaç aylık gideri karşıladığı; aylık gider bilinmiyorsa null. */
    fun monthsCovered(nw: NetWorth, monthlyOutgo: Money): Double? =
        if (monthlyOutgo.minor <= 0) null else (nw.liquid + nw.cash).minor.toDouble() / monthlyOutgo.minor

    /** Bu ayın kaydını ekler ya da günceller; en fazla 36 ay tutulur. */
    fun record(history: List<NetWorthSnapshot>, today: LocalDate, nw: NetWorth): List<NetWorthSnapshot> {
        val key = "${today.year}-${(today.month.ordinal + 1).toString().padStart(2, '0')}"
        val snap = NetWorthSnapshot(key, nw.assets, nw.cardDebt)
        if (history.lastOrNull() == snap) return history
        return (history.filterNot { it.month == key } + snap).sortedBy { it.month }.takeLast(36)
    }

    /** Bu ayın nakit harcamaları, kategoriye göre. */
    fun cashSpend(d: UserData, start: LocalDate, end: LocalDate): List<CashEntry> =
        d.cash.filter { it.kind == CashKind.SPEND && it.date >= start && it.date < end }
}
