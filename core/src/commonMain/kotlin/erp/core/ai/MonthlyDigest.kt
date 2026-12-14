package erp.core.ai

import erp.core.budget.BudgetPlanner
import erp.core.budget.ChargeCheck
import erp.core.budget.SpendCategory
import erp.core.budget.cardKey
import erp.core.model.Money
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.text.tr
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Aylık özet ve uyarılar. Uyarıların hepsi cihazda, kurallarla hesaplanır (anahtar olmadan da çalışır);
 * yapay zekâ isteğe bağlı olarak bu rakamlardan birkaç cümlelik bir yorum yazar ([narrate]).
 */
object MonthlyDigest {
    enum class Level { INFO, WARN }

    data class Alert(val level: Level, val text: String)

    data class Digest(
        val month: LocalDate,
        /** Bu ay bugüne kadar harcanan (kart + nakit, iadeler düşülmüş). */
        val spent: Money,
        /** Geçen ayın aynı gününe kadar harcanan. */
        val spentLastMonthSoFar: Money,
        val lastMonthTotal: Money,
        val byCategory: Map<SpendCategory, Money>,
        val lastMonthByCategory: Map<SpendCategory, Money>,
        val leftToSpend: Money,
        val alerts: List<Alert>,
    ) {
        /** Yapay zekâya giden özet (yalnızca rakamlar ve uyarılar; işlem listesi gitmez). */
        fun facts(): JsonObject = buildJsonObject {
            put("ay", "${month.year}-${(month.month.ordinal + 1).toString().padStart(2, '0')}")
            put("bu_ay_harcanan", spent.format()); put("gecen_ay_ayni_gune_kadar", spentLastMonthSoFar.format())
            put("gecen_ay_toplam", lastMonthTotal.format()); put("kalan_harcanabilir", leftToSpend.format())
            put("kategoriler", buildJsonObject {
                byCategory.entries.sortedByDescending { it.value }.take(8).forEach { (c, x) ->
                    put(c.label, "${x.format()} (geçen ay ${(lastMonthByCategory[c] ?: Money.ZERO).format()})")
                }
            })
            put("uyarilar", buildJsonArray { alerts.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.text)) } })
        }
    }

    private fun firstOf(d: LocalDate) = LocalDate(d.year, d.month, 1)

    fun compute(v: FinanceView): Digest {
        val today = v.today
        val start = firstOf(today)
        val prevStart = start.minus(DatePeriod(months = 1))
        val prevSamePoint = prevStart.plus(DatePeriod(days = today.day)) // geçen ayın aynı gününün ertesi (hariç)
        val spendRows = v.rows.filter { it.tx.type in BudgetPlanner.FLEXIBLE_TYPES }
        fun cash(from: LocalDate, until: LocalDate) = erp.core.budget.AssetPlanner.cashSpend(v.data, from, until)
        fun total(from: LocalDate, until: LocalDate) =
            spendRows.filter { it.tx.date >= from && it.tx.date < until }.map { it.tx.amount }.sum() + cash(from, until).map { it.amount }.sum()
        fun byCat(from: LocalDate, until: LocalDate): Map<SpendCategory, Money> {
            val out = spendRows.filter { it.tx.date >= from && it.tx.date < until }.groupBy { it.category }
                .mapValues { (_, l) -> l.map { it.tx.amount }.sum() }.toMutableMap()
            cash(from, until).forEach { c -> val k = c.category ?: SpendCategory.OTHER; out[k] = (out[k] ?: Money.ZERO) + c.amount }
            return out.filterValues { !it.isZero }
        }
        val tomorrow = today.plus(DatePeriod(days = 1))
        val spent = total(start, tomorrow)
        val lastSoFar = total(prevStart, minOf(prevSamePoint, start))
        val lastTotal = total(prevStart, start)
        val plan = BudgetPlanner.plan(today, v.data, v.statements, v.latest, now = today, fx = v.fx)
        val alerts = mutableListOf<Alert>()

        // Kategori limitleri
        plan.limits.forEach { (c, limit) ->
            val s = plan.spentByCategory[c] ?: Money.ZERO
            if (limit.minor <= 0) return@forEach
            val pct = s.minor * 100 / limit.minor
            if (s > limit) alerts += Alert(Level.WARN, tr("${c.label} limiti aşıldı: ${s.format()} / ${limit.format()}", "${c.label} limit exceeded: ${s.format()} / ${limit.format()}"))
            else if (pct >= 80) alerts += Alert(Level.INFO, tr("${c.label} limitinin %$pct'i kullanıldı", "$pct% of the ${c.label} limit used"))
        }
        if (plan.income.minor > 0 && plan.leftToSpend.isNegative) alerts += Alert(Level.WARN, tr(
            "Bu ay gelirin üzerine çıkıldı: ${plan.leftToSpend.abs().format()} açık var.", "Spending is over income this month: ${plan.leftToSpend.abs().format()} short."))

        // Harcama hızı: geçen ayın aynı gününe göre
        if (lastSoFar.minor > 0 && spent.minor > lastSoFar.minor * 125 / 100 && (spent - lastSoFar).minor >= 1_000_00)
            alerts += Alert(Level.WARN, tr("Bu ay geçen ayın aynı gününe göre ${(spent - lastSoFar).format()} daha fazla harcandı.",
                "${(spent - lastSoFar).format()} more spent than at the same point last month."))

        // Olağandışı işlemler: aynı işyerindeki önceki tutarların 3 katından büyük, ya da son 3 ayın tipik tutarının çok üstünde
        val history = spendRows.filter { it.tx.date < start && it.tx.date >= start.minus(DatePeriod(months = 6)) && it.tx.type == TxType.PURCHASE }
        val typical = history.map { it.tx.amount.minor }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }
        val unusual = spendRows.filter { it.tx.date >= start && it.tx.type == TxType.PURCHASE && it.tx.installment == null }.filter { r ->
            val prior = history.filter { it.merchant == r.merchant }.map { it.tx.amount.minor }.sorted()
            if (prior.size >= 3) r.tx.amount.minor > prior[prior.size / 2] * 3 && r.tx.amount.minor >= 500_00
            else typical > 0 && r.tx.amount.minor >= typical * 8 && r.tx.amount.minor >= 2_000_00
        }.sortedByDescending { it.tx.amount }.take(3)
        unusual.forEach { r ->
            alerts += Alert(Level.INFO, tr("Olağandışı harcama: ${r.merchant} ${r.tx.amount.format()} (${Action.dateText(r.tx.date)})",
                "Unusual spending: ${r.merchant} ${r.tx.amount.format()} (${Action.dateText(r.tx.date)})"))
        }

        // Abonelikler: çift çekim, çekilmeyen, zam
        v.data.subscriptions.filter { it.active }.forEach { s ->
            when (ChargeCheck.check(s, v.statements)?.result) {
                ChargeCheck.Result.DOUBLE -> alerts += Alert(Level.WARN, tr("${s.name} son ekstrede iki kez çekilmiş.", "${s.name} was charged twice in the last statement."))
                ChargeCheck.Result.MISSING -> alerts += Alert(Level.INFO, tr("${s.name} son ekstrede görünmüyor (iptal ya da kart değişikliği?).", "${s.name} is missing from the last statement (cancelled or card changed?)."))
                else -> {}
            }
            val last = s.priceHistory.lastOrNull()
            if (last != null && s.priceHistory.size >= 2 && last.date >= start.minus(DatePeriod(months = 1))) {
                val before = s.priceHistory[s.priceHistory.size - 2].amount
                if (last.amount > before) alerts += Alert(Level.INFO, tr("${s.name} zamlandı: ${before.format()} → ${last.amount.format()}", "${s.name} price went up: ${before.format()} → ${last.amount.format()}"))
            }
        }

        // Yaklaşan kart ödemeleri
        v.latest.forEach { st ->
            val days = today.daysUntil(st.dueDate)
            val left = v.remainingDebt(st)
            if (days in 0..3 && left.minor > 0) alerts += Alert(Level.WARN, tr(
                "${v.cardName(st.cardKey())} son ödemesine ${if (days == 0) "bugün" else "$days gün"}: ${left.format()} ödenmedi.",
                "${v.cardName(st.cardKey())} is due ${if (days == 0) "today" else "in $days days"}: ${left.format()} unpaid."))
            if (st.costOfCredit.minor > 0 && st.statementDate >= prevStart) alerts += Alert(Level.INFO, tr(
                "${v.cardName(st.cardKey())} son ekstresinde ${st.costOfCredit.format()} faiz, vergi ve ücret var.",
                "${v.cardName(st.cardKey())} last statement has ${st.costOfCredit.format()} in interest, tax and fees."))
        }

        return Digest(start, spent, lastSoFar, lastTotal, byCat(start, tomorrow), byCat(prevStart, start), plan.leftToSpend,
            alerts.sortedBy { if (it.level == Level.WARN) 0 else 1 })
    }

    /** Rakamlardan 3–5 cümlelik Türkçe yorum. Yeni rakam üretmesi yasak; yalnızca verilenleri kullanır. */
    suspend fun narrate(transport: AiTransport, digest: Digest): Pair<String, Double?> {
        val prompt = """
            |Aşağıda kullanıcının bu ayki harcama özetinin rakamları var (uygulama hesapladı). Bunlardan Türkçe, samimi ama kısa
            |(3-5 cümle) bir aylık değerlendirme yaz: ne iyi gidiyor, neye dikkat etmeli, bir somut öneri. Yalnızca verilen
            |rakamları kullan, yeni rakam hesaplama ya da uydurma. Madde işareti ve başlık kullanma.
            |
            |${digest.facts()}
            """.trimMargin()
        val reply = OpenRouter.parseReply(transport.post(OpenRouter.request(listOf(OpenRouter.message("user", prompt)), maxTokens = 600, temperature = 0.3)))
        return reply.text?.trim().orEmpty() to reply.costUsd
    }
}
