package erp.core.budget

import erp.core.model.Money
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Kullanıcının elle girdiği tüm veriler (ekstreler hariç). */
@Serializable
data class UserData(
    val version: Int = VERSION,
    val subscriptions: List<Subscription> = emptyList(),
    val bills: List<Bill> = emptyList(),
    val people: List<Person> = emptyList(),
    val settlements: List<Settlement> = emptyList(),
    /** 1 birim dövizin TL karşılığı, ör. "USD" → 43.5. Kullanıcı girer. */
    val fxRates: Map<Currency, Double> = emptyMap(),
    /** Kullanıcının "abonelik değil" dediği ekstre önerileri. */
    val dismissedSuggestions: Set<String> = emptySet(),
    val incomes: List<Income> = emptyList(),
    /** Kategori bazında aylık harcama limiti. */
    val budgets: Map<SpendCategory, Money> = emptyMap(),
    /** İşyeri anahtarı → kullanıcının seçtiği kategori (sonraki işlemlere de uygulanır). */
    val categoryRules: Map<String, SpendCategory> = emptyMap(),
    /** İşyeri anahtarı → kullanıcının verdiği ad (ör. PDF'te harfleri kaybolmuş adlar için). */
    val merchantAliases: Map<String, String> = emptyMap(),
    /** İşlem anahtarı ([txKey]) → not ve etiketler. */
    val txNotes: Map<String, TxNote> = emptyMap(),
    val cardPayments: List<CardPayment> = emptyList(),
    /** Kart anahtarı → kullanıcının girdiği kesim / son ödeme günleri. */
    val cardCycles: Map<String, CardCycle> = emptyMap(),
    val goals: List<PurchaseGoal> = emptyList(),
    val accounts: List<BankAccount> = emptyList(),
    val holdings: List<Holding> = emptyList(),
    val cash: List<CashEntry> = emptyList(),
    val sales: List<SaleItem> = emptyList(),
    val shopping: List<ShoppingItem> = emptyList(),
    /** Alışveriş listesine eklenen ürünlerin kaç kez eklendiği ("sık alınanlar" için). */
    val shoppingHistory: Map<String, Int> = emptyMap(),
    val netWorthHistory: List<NetWorthSnapshot> = emptyList(),
) {
    fun personName(id: String) = if (id == ME) "Ben" else people.firstOrNull { it.id == id }?.name ?: "?"

    companion object {
        /**
         * Bkz. [erp.core.backup.BackupPayload.FORMAT]: bu sınıfa ya da içindeki herhangi bir kayda alan eklendiğinde
         * artırılır (BackupSchemaTest bunu hatırlatır). 1: ilk sürüm. 2: gelir, bütçe, hedef, kesim günü,
         * varlık, nakit, satış, alışveriş ve net varlık alanları (1 olarak kalmışlardı; eski sürüm bunları sessizce düşürürdü).
         */
        const val VERSION = 2
        val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
        /** Dosyadaki eski sürüm numarası taşınmaz: okunan veri artık bu sürümün biçimindedir ve öyle yazılır. */
        fun decode(text: String): UserData = json.decodeFromString(serializer(), text).copy(version = VERSION)
    }

    fun encode(): String = json.encodeToString(serializer(), this)
}

fun newId(): String = kotlin.random.Random.nextLong().toULong().toString(36)
