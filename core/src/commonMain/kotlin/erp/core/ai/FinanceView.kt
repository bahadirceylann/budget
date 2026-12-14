package erp.core.ai

import erp.core.analysis.MerchantNormalizer
import erp.core.budget.BudgetPlanner
import erp.core.budget.Categorizer
import erp.core.budget.Currency
import erp.core.budget.SpendCategory
import erp.core.budget.UserData
import erp.core.budget.cardKey
import erp.core.budget.paymentStatus
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import kotlinx.datetime.LocalDate

/**
 * Asistanın ve aylık özetin baktığı veri: uygulama durumunun salt okunur bir anlık görüntüsü. Hesapların hepsi
 * mevcut çekirdek kodla (bütçe planı, kart döngüsü, kategoriler) yapılır; yapay zekâ yalnızca sonucu anlatır.
 */
class FinanceView(
    val today: LocalDate,
    /** Tüm ekstreler (pasif kartlar, güncel hareketler ve hesap dökümleri dahil). */
    val statements: List<CardStatement>,
    /** Aktif kartların son ekstreleri (borç, faiz ve taksit hesapları bunlarla yapılır). */
    val latest: List<CardStatement>,
    val data: UserData,
    /** Kart anahtarı ("GARANTI-1234") → görünen ad. */
    val cardName: (String) -> String,
    /** Kartın bugünden sonraki ilk son ödeme tarihi. */
    val nextDue: (CardStatement) -> LocalDate,
    /** Döviz tutarının TL karşılığı; kur bilinmiyorsa null. */
    val fx: (Money, Currency) -> Money?,
) {
    /** Her işlem bir kez, ait olduğu kartın adıyla. */
    data class Row(val tx: StatementTransaction, val card: String, val cardKey: String, val category: SpendCategory, val merchant: String)

    val rows: List<Row> by lazy {
        BudgetPlanner.uniqueTransactionRows(statements).map { (st, t) ->
            val key = st.liveOf ?: st.cardKey()
            Row(t, cardName(key), key, Categorizer.categorize(t, data.categoryRules), merchantName(t.description))
        }
    }

    fun merchantName(description: String): String =
        data.merchantAliases[Categorizer.merchantKey(description)] ?: MerchantNormalizer.normalize(description)

    fun remainingDebt(st: CardStatement): Money = if (st.totalDebt.isNegative) st.totalDebt else st.paymentStatus(data.cardPayments).remaining

    val cardKeys: List<Pair<String, String>> get() = latest.map { it.cardKey() }.distinct().map { it to cardName(it) }
}
