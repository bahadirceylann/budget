package erp.core.budget

import erp.core.analysis.MerchantNormalizer
import erp.core.model.CardStatement
import erp.core.model.ForeignAmount
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.text.TrText
import kotlinx.datetime.LocalDate

data class SubscriptionSuggestion(
    val key: String,
    val name: String,
    val amount: Money,
    val foreign: ForeignAmount?,
    val category: SubscriptionCategory,
    val lastDate: LocalDate,
    val paymentMethod: String,
    val matchText: String,
    val occurrences: Int,
    /** Bilinen bir abonelik servisi mi, yoksa tekrarlayan ödemeden mi tahmin edildi? */
    val knownService: Boolean,
    /**
     * Kayıtlı bir aboneliğin yeni fiyatıysa o aboneliğin kimliği: kabul edilince yeni abonelik eklenmez,
     * mevcut olanın tutarı güncellenir (eski fiyat geçmişe yazılır).
     */
    val updates: String? = null,
)

data class BillSuggestion(
    val key: String,
    val title: String,
    val type: BillType,
    val amount: Money,
    val date: LocalDate,
    val paymentMethod: String,
)

/** Ekstre işlemlerinden olası abonelik ve faturaları bulur. */
object Detector {
    private class Service(val pattern: String, val name: String, val category: SubscriptionCategory)

    private val services = listOf(
        Service("NETFLIX", "Netflix", SubscriptionCategory.VIDEO),
        Service("DISNEY", "Disney+", SubscriptionCategory.VIDEO),
        Service("EXXEN", "Exxen", SubscriptionCategory.VIDEO),
        Service("BLUTV", "BluTV", SubscriptionCategory.VIDEO),
        Service("MUBI", "MUBI", SubscriptionCategory.VIDEO),
        Service("PRIMEVIDEO", "Prime Video", SubscriptionCategory.VIDEO),
        Service("YOUTUBE", "YouTube", SubscriptionCategory.VIDEO),
        Service("SPOTIFY", "Spotify", SubscriptionCategory.MUSIC),
        Service("APPLE.COM/BILL", "Apple", SubscriptionCategory.SOFTWARE),
        Service("GOOGLE*ONE", "Google One", SubscriptionCategory.CLOUD),
        Service("ICLOUD", "iCloud+", SubscriptionCategory.CLOUD),
        Service("DROPBOX", "Dropbox", SubscriptionCategory.CLOUD),
        Service("ANTHROPIC", "Claude", SubscriptionCategory.SOFTWARE),
        Service("CLAUDE.AI", "Claude", SubscriptionCategory.SOFTWARE),
        Service("OPENAI", "ChatGPT", SubscriptionCategory.SOFTWARE),
        Service("CHATGPT", "ChatGPT", SubscriptionCategory.SOFTWARE),
        Service("CURSOR", "Cursor", SubscriptionCategory.SOFTWARE),
        Service("GITHUB", "GitHub", SubscriptionCategory.SOFTWARE),
        Service("NOTION", "Notion", SubscriptionCategory.SOFTWARE),
        Service("ADOBE", "Adobe", SubscriptionCategory.SOFTWARE),
        Service("MICROSOFT", "Microsoft 365", SubscriptionCategory.SOFTWARE),
        Service("DUOLINGO", "Duolingo", SubscriptionCategory.SOFTWARE),
        Service("COGNIUS", "Cognius", SubscriptionCategory.SOFTWARE),
        Service("AMAZON PRIME", "Amazon Prime", SubscriptionCategory.SHOPPING),
        Service("AMZN PRIME", "Amazon Prime", SubscriptionCategory.SHOPPING),
        Service("HEPSIBURADA PREMIUM", "Hepsiburada Premium", SubscriptionCategory.SHOPPING),
        Service("TRENDYOL PASS", "Trendyol Pass", SubscriptionCategory.SHOPPING),
        Service("PLAYSTATION", "PlayStation Plus", SubscriptionCategory.GAMING),
        Service("XBOX", "Xbox Game Pass", SubscriptionCategory.GAMING),
        Service("MACFIT", "MACFit", SubscriptionCategory.FITNESS),
    )

    private class Utility(val pattern: String, val type: BillType)

    private val utilities = listOf(
        Utility("DOGALGA", BillType.GAS), Utility("BASKENTGAZ", BillType.GAS), Utility("IGDAS", BillType.GAS),
        Utility("SU VE KA", BillType.WATER), Utility("ASKI", BillType.WATER), Utility("ISKI", BillType.WATER),
        Utility("ENERJISA", BillType.ELECTRICITY), Utility("CK ENERJI", BillType.ELECTRICITY), Utility("ELEKTRIK", BillType.ELECTRICITY),
        Utility("AYEDAS", BillType.ELECTRICITY), Utility("BEDAS", BillType.ELECTRICITY),
        Utility("SUPERONLINE", BillType.INTERNET), Utility("TTNET", BillType.INTERNET), Utility("TURKNET", BillType.INTERNET),
        Utility("KABLONET", BillType.INTERNET), Utility("TURK TELEKOM", BillType.INTERNET),
        Utility("TURKCELL", BillType.PHONE), Utility("VODAFONE", BillType.PHONE),
    )

    /** Kart hareketi ya da nakit notu hangi fatura türüne ait ("BASKENT DOGALGA FAT." → Doğalgaz); bilinmiyorsa null. */
    fun billTypeOf(description: String): BillType? {
        val f = TrText.fold(description)
        return utilities.firstOrNull { TrText.fold(it.pattern) in f }?.type ?: guessBillType(description)
    }

    private fun card(st: CardStatement) = "${st.bank.displayName} •${st.cardLast4}"

    /**
     * Tekilleştirilmiş harcamalar (canlı hareket + sonradan gelen ekstre ya da örtüşen dökümler aynı işlemi iki kez
     * saymasın); aynı işyerinden aynı tutarda iadesi olan harcamalar (iptal edilen deneme, hatalı çekim) çıkarılır.
     */
    private fun netPurchases(statements: List<CardStatement>): List<Pair<CardStatement, StatementTransaction>> {
        val rows = BudgetPlanner.uniqueTransactionRows(statements)
        val refunds = rows.filter { it.second.type == TxType.REFUND }
            .groupingBy { (_, tx) -> MerchantNormalizer.normalize(tx.description) to tx.amount.abs() }.eachCount().toMutableMap()
        return rows.filter { (_, tx) -> tx.type == TxType.PURCHASE }.filter { (_, tx) ->
            val k = MerchantNormalizer.normalize(tx.description) to tx.amount.abs()
            val left = refunds[k] ?: 0
            if (left > 0) { refunds[k] = left - 1; false } else true
        }
    }

    fun subscriptions(statements: List<CardStatement>, data: UserData): List<SubscriptionSuggestion> {
        val purchases = netPurchases(statements).filter { (_, tx) -> tx.installment == null }
        val out = mutableMapOf<String, SubscriptionSuggestion>()

        // 1) Bilinen servisler: her farklı tutar ayrı bir abonelik olabilir (ör. Apple'da birden fazla)
        for ((st, tx) in purchases) {
            val f = TrText.fold(tx.description)
            val svc = services.firstOrNull { TrText.fold(it.pattern) in f } ?: continue
            if (utilities.any { TrText.fold(it.pattern) in f }) continue
            val key = "${svc.name}|${tx.amount.minor}"
            val prev = out[key]
            out[key] = SubscriptionSuggestion(
                key, svc.name, tx.amount, tx.foreign, svc.category,
                maxOf(prev?.lastDate ?: tx.date, tx.date), card(st), svc.pattern, (prev?.occurrences ?: 0) + 1, knownService = true,
            )
        }

        // 2) Bilinmeyen ama farklı aylarda aynı tutarla tekrarlayan ödemeler. Ay, işlemin tarihinden alınır:
        // aynı ay içinde yüklenen iki döküm tek seferlik iki alışverişi "tekrarlayan" göstermesin
        purchases.groupBy { (_, tx) -> MerchantNormalizer.normalize(tx.description) to tx.amount }
            .filter { (_, list) -> list.map { (_, tx) -> tx.date.year * 12 + tx.date.month.ordinal }.distinct().size >= 2 }
            .forEach { (k, list) ->
                val (name, amount) = k
                val key = "$name|${amount.minor}"
                if (key in out || services.any { TrText.fold(it.name) == TrText.fold(name) }) return@forEach
                val (st, tx) = list.maxBy { it.second.date }
                out[key] = SubscriptionSuggestion(key, name, amount, tx.foreign, SubscriptionCategory.OTHER, tx.date, card(st),
                    name, list.size, knownService = false)
            }

        return out.values
            .filter { it.key !in data.dismissedSuggestions }
            .filter { s -> data.subscriptions.none { it.matches(s) } }
            .filter { s -> utilities.none { TrText.fold(it.pattern) in TrText.fold(s.name) } }
            .mapNotNull { s ->
                // Aynı servisin kayıtlı aboneliği başka tutarla duruyorsa bu yeni bir abonelik değil, büyük olasılıkla
                // zamdır: son fiyat kaydından sonra görüldüyse "fiyat güncellemesi" olarak önerilir, eskiyse gösterilmez
                // zamdır. Ama aynı serviste birden çok abonelik olabilir (Apple'da iCloud + Music): eski tutar yeni tutarın
                // ilk görüldüğü günden sonra da çekiliyorsa ikisi ayrı aboneliktir.
                val same = data.subscriptions.filter { it.active && it.currency == Currency.TRY && it.sameService(s) }
                if (same.isEmpty()) return@mapNotNull s
                val charges = purchases.map { it.second }.filter { tx ->
                    val f = TrText.fold(tx.description)
                    TrText.fold(s.matchText) in f || TrText.fold(MerchantNormalizer.normalize(tx.description)) == TrText.fold(s.matchText)
                }
                val firstNew = charges.filter { it.amount == s.amount }.minOfOrNull { it.date } ?: s.lastDate
                val replaced = same.filter { sub -> charges.none { it.amount == sub.amount && it.date >= firstNew } }
                val sub = replaced.singleOrNull() ?: return@mapNotNull s
                if (s.lastDate > sub.lastPriceDate) s.copy(updates = sub.id, name = sub.name) else null
            }
            .sortedByDescending { it.amount }
    }

    private val Subscription.lastPriceDate get() = priceHistory.lastOrNull()?.date ?: renewalAnchor

    private fun Subscription.sameService(s: SubscriptionSuggestion): Boolean {
        val m = matchText ?: name
        return TrText.fold(m) == TrText.fold(s.matchText) || TrText.fold(name) == TrText.fold(s.name)
    }

    private fun Subscription.matches(s: SubscriptionSuggestion): Boolean =
        sameService(s) && (currency != Currency.TRY || amount == s.amount || priceHistory.any { it.amount == s.amount })

    fun bills(statements: List<CardStatement>, data: UserData): List<BillSuggestion> =
        netPurchases(statements).mapNotNull { (st, tx) ->
            val f = TrText.fold(tx.description)
            val utility = utilities.firstOrNull { TrText.fold(it.pattern) in f }
            if (utility == null && "FAT.ODE" !in f && "FATURA" !in f) return@mapNotNull null
            val title = MerchantNormalizer.normalize(tx.description)
            // Eski anahtar (işyerisiz) ile yoksayılmış öneriler de gizli kalsın
            if ("bill|${tx.date}|${tx.amount.minor}" in data.dismissedSuggestions) return@mapNotNull null
            BillSuggestion(
                // İşyeri de anahtarda: aynı gün aynı tutarda ödenen iki ayrı fatura (iki GSM hattı) tek "Yoksay"la kaybolmasın
                key = "bill|${tx.date}|${tx.amount.minor}|${TrText.fold(title)}",
                title = title,
                type = utility?.type ?: BillType.OTHER,
                amount = tx.amount, date = tx.date, paymentMethod = card(st),
            )
        }
            .distinctBy { it.key }
            .filter { it.key !in data.dismissedSuggestions }
            // Ödeme günü elle bir iki gün farklı girilmiş olabilir: aynı tutar ve türde ±3 gün içinde ödenmiş fatura varsa önerme
            .filter { s -> data.bills.none { b -> b.amount == s.amount && b.type == s.type && b.paidDate?.let { kotlin.math.abs(it.toEpochDays() - s.date.toEpochDays()) <= 3 } == true } }
            .sortedByDescending { it.date }
}
