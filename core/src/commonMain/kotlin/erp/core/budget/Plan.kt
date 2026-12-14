package erp.core.budget

import erp.core.text.TrText
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.model.sum
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** Düzenli gelir (maaş, burs, kira geliri…). Her ay [day]. gün yatar. */
@Serializable
data class Income(
    val id: String,
    val name: String,
    val amount: Money,
    val day: Int = 1,
    val active: Boolean = true,
    val note: String = "",
)

/** İşlem satırına eklenen not ve etiketler. */
@Serializable
data class TxNote(val note: String = "", val tags: List<String> = emptyList()) {
    val isEmpty get() = note.isBlank() && tags.isEmpty()
}

/**
 * Ekstre kesildikten sonra yapılan kart ödemesi (uygulamaya elle girilir).
 * Bir sonraki ekstre yüklendiğinde ekstredeki ödeme satırı bunun yerine geçer.
 */
@Serializable
data class CardPayment(
    val id: String,
    val cardKey: String,
    /** Hangi ekstre için ödendiği. */
    val statementDate: LocalDate,
    val amount: Money,
    val date: LocalDate,
    /** Ödemenin yapıldığı hesap (seçildiyse bakiyesinden düşülür). */
    val accountId: String? = null,
)

/** İşlemin kalıcı kimliği: not, etiket gibi ek bilgiler buna bağlanır. Yeniden okumada değişmez. */
fun txKey(cardKey: String, t: StatementTransaction) = "$cardKey|${t.date}|${t.amount.minor}|${t.description.trim()}"

fun CardStatement.cardKey() = "$bank-$cardLast4"

/** Bir ekstrenin ödeme durumu: elle girilen ödemeler + ekstreden sonra yüklenen ekstrelerdeki ödemeler. */
data class PaymentStatus(val paid: Money, val remaining: Money, val minimumCovered: Boolean, val fullyPaid: Boolean)

fun CardStatement.paymentStatus(payments: List<CardPayment>): PaymentStatus {
    val paid = payments.filter { it.cardKey == cardKey() && it.statementDate == statementDate }.map { it.amount }.sum()
    val remaining = (totalDebt - paid).let { if (it.isNegative) Money.ZERO else it }
    return PaymentStatus(paid, remaining, paid >= minimumPayment, paid >= totalDebt)
}

/** Ayın bütçe özeti. Tüm tutarlar TL. */
data class MonthPlan(
    val month: LocalDate,
    val income: Money,
    val subscriptions: Money,
    val bills: Money,
    val installments: Money,
    /** Bu ay kartlardan yapılan tüm harcamalar (iadeler düşülmüş). */
    val spent: Money,
    /**
     * Sabit giderlere zaten sayılanlar (kayıtlı aboneliklere uyan hareketler, faturalar kayıtlardan sayılıyorsa
     * fatura kategorisi, taksit satırları) çıkarıldıktan sonra kalan "serbest" harcama. Kalan hesabında çift sayımı önler.
     */
    val flexibleSpent: Money,
    val spentByCategory: Map<SpendCategory, Money>,
    val limits: Map<SpendCategory, Money>,
    /** Satın alma hedefleri için bu ay ayrılacak (ya da ayrılan) tutar ve taksitli hedeflerin taksitleri. */
    val goals: Money = Money.ZERO,
    /** Kuru girilmediği için aboneliklere katılamayan para birimleri (bu abonelikler toplamda yok). */
    val missingRates: Set<Currency> = emptySet(),
) {
    val fixed get() = subscriptions + bills + installments
    /** Gelirden sabit giderler, hedeflere ayrılan ve harcananlar düşülünce kalan. */
    val leftToSpend get() = income - fixed - goals - flexibleSpent
    val overLimit get() = limits.filter { (c, lim) -> (spentByCategory[c] ?: Money.ZERO) > lim }.keys
}

object BudgetPlanner {
    fun firstOfMonth(d: LocalDate) = LocalDate(d.year, d.month, 1)

    /** [month] ayında harcanan (alışveriş + nakit avans − iade, faiz/vergi/ücret dahil) işlemler, kategoriye göre. */
    fun spendByCategory(
        statements: List<CardStatement>, rules: Map<String, SpendCategory>, from: LocalDate, until: LocalDate,
    ): Map<SpendCategory, Money> = uniqueTransactions(statements)
        .filter { it.date >= from && it.date < until && it.type in FLEXIBLE_TYPES }
        .groupBy { Categorizer.categorize(it, rules) }
        .mapValues { (_, l) -> l.map { it.amount }.sum() }
        .filterValues { it.minor != 0L }

    /** Aynı işlem iki ekstrede birden görünürse (taksit hariç) bir kez sayılır. */
    fun uniqueTransactions(statements: List<CardStatement>): List<StatementTransaction> =
        uniqueTransactionRows(statements).map { it.second }

    /**
     * Her işlem bir kez, göründüğü ekstreyle birlikte. Aynı işlem birden çok ekstrede görünürse (ör. güncel
     * hareketlerde ve sonra gerçek ekstrede) gerçek ekstredeki, o da yoksa en eski ekstredeki tutulur.
     * Aynı ekstrede birebir aynı iki işlem (aynı gün iki kahve) ise ikisi de sayılır.
     */
    fun uniqueTransactionRows(statements: List<CardStatement>): List<Pair<CardStatement, StatementTransaction>> {
        val taken = mutableMapOf<String, Int>()
        val out = mutableListOf<Pair<CardStatement, StatementTransaction>>()
        for (st in statements.sortedWith(compareBy<CardStatement>({ it.liveOf != null }, { it.statementDate }))) {
            val seenHere = mutableMapOf<String, Int>()
            for (t in st.transactions) {
                val key = txKey(st.cardKey(), t) + "|" + (t.installment?.current ?: "")
                val n = (seenHere[key] ?: 0) + 1
                seenHere[key] = n
                if (n > (taken[key] ?: 0)) { taken[key] = n; out += st to t }
            }
        }
        return out
    }

    /**
     * Banka aylık taksit toplamını vermiyorsa (ör. Garanti) ekstredeki taksit satırlarından hesaplanır; taksitli
     * iadeler düşülür. Son ödemesi bu ay (ya da sonra) olan ekstrenin bütün taksitleri, son taksit (6/6) ve tek
     * taksit (1/1) dahil, bu ay ödenir. Ekstre daha önce ödendiyse bu ayın yükü, bitmemiş taksitlerin bir sonrakidir.
     */
    fun installmentLoad(st: CardStatement, month: LocalDate): Money {
        val payableThisMonth = st.dueDate >= firstOfMonth(month)
        return st.transactions
            .filter { it.type == TxType.PURCHASE || it.type == TxType.REFUND }
            .filter { it.installment.let { i -> i != null && (payableThisMonth || i.current < i.total) } }
            .map { it.amount }.sum()
    }

    /** Kart hareketi aboneliğin çekim tutarına yakın mı (kur ve küçük zamlar için %20 pay, en az 5 TL)? */
    internal fun isNearAmount(amount: Money, charge: Money): Boolean {
        val tolerance = maxOf(charge.abs().minor / 5, 500L)
        return kotlin.math.abs(amount.minor - charge.minor) <= tolerance
    }

    val SPEND_TYPES = setOf(TxType.PURCHASE, TxType.CASH_ADVANCE, TxType.REFUND)
    /** Gerçek nakit çıkışı olan türler: faiz, vergi ve kart ücretleri de kalan bütçeden düşer. */
    val FLEXIBLE_TYPES = SPEND_TYPES + setOf(TxType.FEE, TxType.INTEREST, TxType.TAX)

    fun plan(
        today: LocalDate, data: UserData, statements: List<CardStatement>, latest: List<CardStatement>,
        /** Gerçek bugün (hedeflerin aylık payı buna göre hesaplanır); [today] planın ayıdır. */
        now: LocalDate = today,
        /** TL karşılığı; kur bilinmiyorsa null (o kalem toplama katılmaz, [MonthPlan.missingRates]'e yazılır). */
        fx: (Money, Currency) -> Money?,
    ): MonthPlan {
        val start = firstOfMonth(today)
        val end = start.plus(DatePeriod(months = 1))
        // Denemesi bu ayın sonuna kadar süren abonelik bu ay ücret çekmez
        val activeSubs = data.subscriptions.filter { it.active && (it.trialEnd == null || it.trialEnd < end) }
            .map { it to fx(it.monthlyAmount, it.currency) }
        val subs = activeSubs.mapNotNull { it.second }.sum()
        val missingRates = activeSubs.filter { it.second == null }.map { it.first.currency }.toSet()
        val billsThisMonth = data.bills.filter { it.dueDate >= start && it.dueDate < end }
        // Bu ay faturası henüz girilmemiş türler için son üç ayın ortalaması: yalnızca faturası olan aylara bölünür
        // (tek aylık veri varsa o ayın tutarı; olmayan aylar sıfır gider sayılmaz)
        val billTypesEntered = billsThisMonth.map { it.type }.toSet()
        val estimated = data.bills.filter { it.type !in billTypesEntered && it.dueDate >= start.minus(DatePeriod(months = 3)) && it.dueDate < start }
            .groupBy { it.type }.values.map { l ->
                val months = l.map { firstOfMonth(it.dueDate) }.distinct().size
                Money(l.sumOf { it.myShare().minor } / months)
            }
        val bills = billsThisMonth.map { it.myShare() }.sum() + estimated.sum()
        // Faturası kayıtlardan (girilen ya da tahmin edilen) sayılan türler: yalnızca bu türlere ait kart/nakit ödemeleri
        // serbest harcamadan çıkarılır. Türü anlaşılamayan ya da kaydı olmayan fatura ödemesi kalan bütçeden düşer.
        val trackedBillTypes = billTypesEntered + data.bills.filter { it.type !in billTypesEntered && it.dueDate >= start.minus(DatePeriod(months = 3)) && it.dueDate < start }.map { it.type }
        val installments = latest.map { st -> st.monthlyInstallmentTotal ?: installmentLoad(st, start) }.sum()
        // Nakit harcamalar da bütçeye sayılır (kategorisizler "Diğer")
        val cashSpend = AssetPlanner.cashSpend(data, start, end)
        val byCat = spendByCategory(statements, data.categoryRules, start, end).toMutableMap().apply {
            cashSpend.forEach { e -> val c = e.category ?: SpendCategory.OTHER; this[c] = (this[c] ?: Money.ZERO) + e.amount }
        }
        // Sabit giderlere zaten sayılan kart hareketleri serbest harcamadan çıkarılır, diğerleri (ör. kayıtlı aboneliği
        // olmayan tek seferlik bir dijital alışveriş) kalan bütçeden düşer:
        //  - kayıtlı (ve tutarı sayılan) bir aboneliğe uyan hareket, kategorisi ne olursa olsun
        //  - fatura kategorisindeki hareket, ancak o fatura türü (elektrik, doğalgaz…) bu ay kayıtlardan sayılıyorsa
        //    (eşleştirme metni yoksa adın tamamı ya da ilk kelimesi: "YouTube Premium" → "GOOGLE *YouTube Member")
        //    Yalnızca ilk kelimeyle eşleşen ("AMAZON", "GOOGLE", "APPLE") hareket, tutarı aboneliğin çekim tutarına
        //    yakınsa sayılır: aynı markadan yapılan sıradan alışveriş kalan bütçeden düşmeye devam eder.
        val strongNeedles = mutableSetOf<String>()
        val weakNeedles = mutableListOf<Pair<String, Money>>()
        activeSubs.filter { it.second != null }.forEach { (s, _) ->
            val name = TrText.fold(s.name).trim()
            val match = s.matchText?.let { TrText.fold(it).trim() }
            if (match != null) { if (match.length >= 3) strongNeedles += match; return@forEach }
            if (name.length >= 3) strongNeedles += name
            val first = name.substringBefore(' ')
            val charge = fx(s.amount, s.currency)
            if (first != name && first.length >= 3 && charge != null) weakNeedles += first to charge
        }
        fun coveredBySub(t: StatementTransaction): Boolean {
            val d = TrText.fold(t.description)
            if (strongNeedles.any { it in d }) return true
            return weakNeedles.any { (needle, charge) -> needle in d && isNearAmount(t.amount, charge) }
        }
        fun countedAsBill(desc: String) = Detector.billTypeOf(desc)?.let { it in trackedBillTypes } == true
        val flexible = uniqueTransactions(statements)
            .filter { it.date >= start && it.date < end && it.type in FLEXIBLE_TYPES && it.installment == null }
            .filterNot { coveredBySub(it) }
            .filterNot { Categorizer.categorize(it, data.categoryRules) == SpendCategory.BILLS && countedAsBill(it.description) }
            .map { it.amount }.sum() +
            cashSpend.filterNot { it.category == SpendCategory.BILLS && (trackedBillTypes.isNotEmpty() && it.note.isBlank() || countedAsBill(it.note)) }.map { it.amount }.sum()
        return MonthPlan(
            month = start,
            income = data.incomes.filter { it.active }.map { it.amount }.sum(),
            subscriptions = subs, bills = bills, installments = installments,
            spent = byCat.values.sum(), flexibleSpent = flexible, spentByCategory = byCat, limits = data.budgets,
            goals = GoalPlanner.forMonth(data.goals, start, now),
            missingRates = missingRates,
        )
    }
}
