package erp.core.model

import erp.core.text.tr

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * Kartı veren banka. Kayıtlarda adıyla ([name]) saklanır: yeni banka eklemek eski verileri bozmaz, silmek bozar.
 * Kural tabanlı okuyucusu yalnızca Garanti, İş Bankası ve Enpara'nın var; diğerleri yapay zekâyla okunur.
 */
@Serializable
enum class Bank(private val trName: String, private val enName: String, private val aliases: List<String> = emptyList()) {
    GARANTI("Garanti BBVA", "Garanti BBVA", listOf("GARANTI", "BONUS")),
    ISBANK("İş Bankası", "İş Bankası", listOf("IS BANK", "ISBANK", "TURKIYE IS", "MAXIMUM", "ISCEP")),
    ENPARA("Enpara", "Enpara", listOf("ENPARA")),
    AKBANK("Akbank", "Akbank", listOf("AKBANK", "AXESS", "WINGS")),
    YAPIKREDI("Yapı Kredi", "Yapı Kredi", listOf("YAPI KREDI", "YAPIKREDI", "WORLD CARD", "WORLDCARD")),
    ZIRAAT("Ziraat Bankası", "Ziraat Bankası", listOf("ZIRAAT", "BANKKART")),
    HALKBANK("Halkbank", "Halkbank", listOf("HALKBANK", "HALK BANK", "PARAF")),
    VAKIFBANK("VakıfBank", "VakıfBank", listOf("VAKIF")),
    QNB("QNB", "QNB", listOf("QNB", "FINANSBANK", "CARDFINANS")),
    DENIZBANK("DenizBank", "DenizBank", listOf("DENIZBANK", "DENIZ BANK")),
    TEB("TEB", "TEB", listOf("TEB", "CEPTETEB")),
    ING("ING", "ING", listOf("ING")),
    KUVEYTTURK("Kuveyt Türk", "Kuveyt Türk", listOf("KUVEYT")),
    /** CSV / Excel ile içe aktarılan, okuyucusu olmayan banka ya da hesap. */
    OTHER("Diğer", "Other");

    val displayName get() = tr(trName, enName)

    companion object {
        /**
         * Serbest yazılmış banka adından (yapay zekânın okuduğu "Garanti BBVA", "Türkiye İş Bankası") banka.
         * Enpara, QNB'den önce bakılır: Enpara ekstrelerinde ikisi de geçer.
         */
        fun fromName(name: String?): Bank? {
            if (name.isNullOrBlank()) return null
            val f = erp.core.text.TrText.fold(name)
            // Kısa adlar ("TEB", "ING") yalnızca ayrı kelime olarak eşleşir: "TEBRIK" TEB değildir
            fun word(a: String) = Regex("(^|[^A-Z0-9])" + Regex.escape(a) + "([^A-Z0-9]|$)").containsMatchIn(f)
            return entries.filter { it != OTHER }.firstOrNull { b -> b.aliases.any(::word) }
        }
    }
}

@Serializable
enum class TxType(private val trLabel: String, private val enLabel: String) {
    PURCHASE("Harcama", "Purchase"),
    PAYMENT("Ödeme", "Payment"),
    REFUND("İade", "Refund"),
    INTEREST("Faiz", "Interest"),
    TAX("Vergi (KKDF/BSMV)", "Tax (KKDF/BSMV)"),
    FEE("Ücret", "Fee"),
    CASH_ADVANCE("Nakit avans", "Cash advance");

    val label get() = tr(trLabel, enLabel)
}

@Serializable
data class Installment(val current: Int, val total: Int, val totalAmount: Money) {
    val remaining get() = total - current
}

@Serializable
data class ForeignAmount(val amount: String, val currency: String)

/**
 * Ekstredeki tek bir satır.
 * [amount] pozitifse borcu artırır (harcama, faiz), negatifse azaltır (ödeme, iade).
 */
@Serializable
data class StatementTransaction(
    val date: LocalDate,
    val description: String,
    val amount: Money,
    val type: TxType,
    val installment: Installment? = null,
    val foreign: ForeignAmount? = null,
    /** Bankanın kendi verdiği kategori (ör. Garanti: "Süpermarket"). */
    val bankCategory: String? = null,
    /** Bonus / MaxiPuan gibi kazanılan puan (TL karşılığı). */
    val reward: Money? = null,
)

/** Aylık faiz oranları, yüzde olarak (ör. 3.25 = %3,25). */
@Serializable
data class InterestRates(
    val purchaseMonthly: Double,
    val cashAdvanceMonthly: Double,
    val purchaseLateMonthly: Double,
    val cashAdvanceLateMonthly: Double,
)

@Serializable
data class CardStatement(
    val bank: Bank,
    val cardLast4: String,
    val statementDate: LocalDate,
    val dueDate: LocalDate,
    val totalDebt: Money,
    val minimumPayment: Money,
    val previousBalance: Money,
    val creditLimit: Money? = null,
    val availableLimit: Money? = null,
    val nextStatementDate: LocalDate? = null,
    val nextDueDate: LocalDate? = null,
    val rates: InterestRates? = null,
    val minimumPaymentRatePercent: Double? = null,
    /** Bu ay ödenecek taksitlerin toplamı (bankanın bildirdiği). */
    val monthlyInstallmentTotal: Money? = null,
    /** Gelecek dönemlere kalan taksit borcu (bankanın bildirdiği). */
    val remainingInstallmentTotal: Money? = null,
    val transactions: List<StatementTransaction>,
    /**
     * Ekran görüntüsünden eklenen, henüz ekstreye girmemiş hareketler için: ait oldukları kartın anahtarı
     * (ör. "GARANTI-1234"). Bu kayıtlar Diğer bankası olarak tutulur, borç hesabına katılmaz.
     */
    val liveOf: String? = null,
) {
    private fun total(vararg types: TxType) =
        transactions.filter { it.type in types }.map { it.amount }.sum()

    val purchases get() = total(TxType.PURCHASE, TxType.CASH_ADVANCE)
    val refunds get() = total(TxType.REFUND)
    val payments get() = total(TxType.PAYMENT)
    val interest get() = total(TxType.INTEREST)
    val taxes get() = total(TxType.TAX)
    val fees get() = total(TxType.FEE)

    /** Faiz + vergi + ücret: borç kullanmanın bu dönemki maliyeti. */
    val costOfCredit get() = interest + taxes + fees

    /** Satırların toplamından hesaplanan borç. */
    val computedDebt get() = previousBalance + transactions.map { it.amount }.sum()

    /** Okuyucunun doğruluğunu kontrol eder: satırlar ekstre borcunu tutuyor mu? */
    val reconciles get() = computedDebt == totalDebt

    val limitUsagePercent: Double?
        get() {
            val limit = creditLimit ?: return null
            val avail = availableLimit ?: return null
            if (limit.minor == 0L) return null
            return (limit - avail).minor * 100.0 / limit.minor
        }
}

/**
 * Ekstrenin kalıcı kimliği (veritabanı satırı, bellekteki eşleme). Canlı hareketler kartın kendi anahtarıyla
 * tutulur: Diğer bankası + son 4 hane + tarih, farklı bankalardaki aynı son 4 haneli iki kartın canlı
 * hareketlerini (ya da aynı günün CSV dökümünü) tek kimlikte birleştirip birini silerdi.
 */
fun CardStatement.storageKey(): String = liveOf?.let { "LIVE-$it" } ?: "$bank-$cardLast4-$statementDate"
