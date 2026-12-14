package erp.core.analysis

import erp.core.budget.BudgetPlanner
import erp.core.budget.CashEntry
import erp.core.budget.CashKind
import erp.core.budget.Categorizer
import erp.core.budget.SpendCategory
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.sum
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** Birden çok aylık ekstre biriktikçe anlam kazanan harcama istatistikleri. */
object Stats {
    fun monthOf(d: LocalDate) = LocalDate(d.year, d.month, 1)

    private fun spending(statements: List<CardStatement>): List<StatementTransaction> =
        BudgetPlanner.uniqueTransactions(statements).filter { it.type in BudgetPlanner.SPEND_TYPES }

    /**
     * Ay → kategori → harcama. Aylar eskiden yeniye, aradaki boş aylar dahil.
     * Nakit harcamalar da sayılır (kategorisizler "Diğer"), Aylık Bütçe ile aynı toplam çıksın.
     */
    fun monthly(statements: List<CardStatement>, rules: Map<String, SpendCategory>, cash: List<CashEntry> = emptyList()): List<Pair<LocalDate, Map<SpendCategory, Money>>> {
        val txs = spending(statements)
        val cashSpend = cash.filter { it.kind == CashKind.SPEND }
        if (txs.isEmpty() && cashSpend.isEmpty()) return emptyList()
        val byMonth = txs.groupBy { monthOf(it.date) }
        val cashByMonth = cashSpend.groupBy { monthOf(it.date) }
        val last0 = maxOf(byMonth.keys.maxOrNull() ?: LocalDate(1, 1, 1), cashByMonth.keys.maxOrNull() ?: LocalDate(1, 1, 1))
        // En fazla son 10 yıl: hatalı tarihli tek bir kayıt binlerce boş ay açıp ekranı kilitlemesin
        val floor = LocalDate(last0.year - 10, last0.month, 1)
        val first = maxOf(floor, minOf(byMonth.keys.minOrNull() ?: LocalDate(9999, 1, 1), cashByMonth.keys.minOrNull() ?: LocalDate(9999, 1, 1)))
        val last = maxOf(byMonth.keys.maxOrNull() ?: LocalDate(1, 1, 1), cashByMonth.keys.maxOrNull() ?: LocalDate(1, 1, 1))
        val out = mutableListOf<Pair<LocalDate, Map<SpendCategory, Money>>>()
        var m = first
        while (m <= last) {
            val cats = byMonth[m].orEmpty().groupBy { Categorizer.categorize(it, rules) }.mapValues { (_, l) -> l.map { it.amount }.sum() }.toMutableMap()
            cashByMonth[m].orEmpty().forEach { e -> val c = e.category ?: SpendCategory.OTHER; cats[c] = (cats[c] ?: Money.ZERO) + e.amount }
            out += m to cats
            m = LocalDate(if (m.month.ordinal == 11) m.year + 1 else m.year, (m.month.ordinal + 1) % 12 + 1, 1)
        }
        return out
    }

    /** Haftanın günlerine göre kart harcaması (Pazartesi = 0); [until] verilirse o tarih hariç üst sınırdır. */
    fun byWeekday(statements: List<CardStatement>, from: LocalDate? = null, until: LocalDate? = null): List<Money> {
        val txs = spending(statements).filter { (from == null || it.date >= from) && (until == null || it.date < until) }
        return (0 until 7).map { d -> txs.filter { it.date.dayOfWeek.ordinal == d }.map { it.amount }.sum() }
    }

    data class MerchantChange(val name: String, val current: Money, val previous: Money) {
        val delta get() = current - previous
    }

    /** [month] ile önceki ay arasında harcaması en çok artan işyerleri. */
    private fun merchantSums(txs: List<StatementTransaction>, m: LocalDate, aliases: Map<String, String>) = txs.filter { monthOf(it.date) == m }
        .groupBy { aliases[Categorizer.merchantKey(it.description)] ?: MerchantNormalizer.normalize(it.description) }
        .mapValues { (_, l) -> l.map { it.amount }.sum() }

    /** Ayın en çok harcanan işyerleri (önceki aya göre artıp azalmasından bağımsız). */
    fun topMerchants(statements: List<CardStatement>, month: LocalDate, aliases: Map<String, String> = emptyMap(), limit: Int = 6): List<Pair<String, Money>> =
        merchantSums(spending(statements), month, aliases).toList().filter { it.second.minor > 0 }.sortedByDescending { it.second.minor }.take(limit)

    fun risingMerchants(statements: List<CardStatement>, month: LocalDate, aliases: Map<String, String> = emptyMap(), limit: Int = 6): List<MerchantChange> {
        val prev = month.minus(DatePeriod(months = 1))
        val txs = spending(statements)
        val cur = merchantSums(txs, month, aliases)
        val old = merchantSums(txs, prev, aliases)
        return (cur.keys + old.keys).map { MerchantChange(it, cur[it] ?: Money.ZERO, old[it] ?: Money.ZERO) }
            .filter { it.delta.minor > 0 }.sortedByDescending { it.delta.minor }.take(limit)
    }

    /** Ekstre dönemine göre faiz + vergi + ücret (borç kullanmanın maliyeti). */
    fun creditCostByMonth(statements: List<CardStatement>): List<Pair<LocalDate, Money>> =
        statements.groupBy { monthOf(it.statementDate) }.map { (m, l) -> m to l.map { it.costOfCredit }.sum() }.sortedBy { it.first }

    fun creditCostInYear(statements: List<CardStatement>, year: Int): Money =
        statements.filter { it.statementDate.year == year }.map { it.costOfCredit }.sum()
}
