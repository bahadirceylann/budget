package erp.core.budget

import erp.core.model.Bank
import erp.core.model.CardStatement
import erp.core.model.TxType
import erp.core.text.TrText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * Aboneliğin son ekstre döneminde gerçekten çekilip çekilmediğini kontrol eder:
 * hiç çekilmemişse (iptal edilmiş ya da kart değişmiş olabilir) ya da iki kez çekilmişse uyarır.
 */
object ChargeCheck {
    enum class Result { OK, MISSING, DOUBLE }

    data class Check(val result: Result, val count: Int, val periodEnd: LocalDate)

    fun check(s: Subscription, statements: List<CardStatement>): Check? {
        if (!s.active || s.cycle != Cycle.MONTHLY) return null
        val needle = TrText.fold(s.matchText ?: s.name).trim().takeIf { it.length >= 3 } ?: return null
        // Yalnızca gerçek kart ekstreleri: CSV dökümü ya da bugün tarihli güncel hareketler dönemi kaydırmasın
        val real = statements.filter { it.liveOf == null && it.bank != Bank.OTHER }
        // Aboneliğin kartı: en son çekildiği kart. İki ayrı kartta aynı servis varsa biri öbürünü "çift" göstermez
        val card = real.flatMap { st -> st.transactions.filter { needle in TrText.fold(it.description) }.map { st to it } }
            .maxByOrNull { it.second.date }?.first?.cardKey()
            ?: return null // ekstrede hiç görünmeyen (başka yoldan ödenen) abonelik için uyarma
        val history = real.filter { it.cardKey() == card }
        val end = history.maxOf { it.statementDate }
        val start = end.minus(DatePeriod(months = 1))
        // Abonelik bu dönemden sonra başladıysa ya da deneme sürüyorsa kontrol anlamsız
        if (s.renewalAnchor > end || (s.trialEnd != null && s.trialEnd > start)) return null
        val charges = BudgetPlanner.uniqueTransactions(history)
            .filter { it.type == TxType.PURCHASE && it.date > start && it.date <= end && needle in TrText.fold(it.description) }
        return when {
            charges.size >= 2 -> Check(Result.DOUBLE, charges.size, end)
            charges.isEmpty() -> Check(Result.MISSING, 0, end)
            else -> Check(Result.OK, 1, end)
        }
    }
}
