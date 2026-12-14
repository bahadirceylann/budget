package erp.core.ai

import erp.core.analysis.Stats
import erp.core.budget.BillType
import erp.core.budget.BudgetPlanner
import erp.core.budget.Categorizer
import erp.core.budget.ChargeCheck
import erp.core.budget.Currency
import erp.core.budget.Cycle
import erp.core.budget.GoalPlanner
import erp.core.budget.SpendCategory
import erp.core.budget.cardKey
import erp.core.budget.formatIn
import erp.core.budget.parseUserAmount
import erp.core.model.Money
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.text.TrText
import erp.core.text.tr
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Araç çağırmalı sohbet asistanı. Model hiçbir hesabı kendisi yapmaz: soruyu yanıtlamak için aşağıdaki araçları
 * çağırır, araçlar [FinanceView] üzerinden uygulamanın kendi hesaplarıyla sonuç döner, model de sonucu anlatır.
 * Veri değiştiren araçlar hiçbir şeyi değiştirmez: [Action] önerisi üretir, kullanıcı onaylarsa uygulanır.
 */
class Assistant(private val transport: AiTransport) {
    /** Bir tur: modelin yanıtı, onay bekleyen öneriler ve bu turun toplam ücreti. */
    data class Turn(val text: String, val actions: List<Action>, val costUsd: Double)

    /**
     * [history]: önceki mesajlar (OpenRouter biçiminde; sistem mesajı hariç). Bu turun mesajları sona eklenir,
     * böylece sohbet sürer. [quick] doğal dille hızlı giriş içindir: model soru sormadan kaydı önerir.
     */
    suspend fun send(view: FinanceView, history: MutableList<JsonObject>, userText: String, quick: Boolean = false): Turn {
        history += OpenRouter.message("user", userText)
        val actions = mutableListOf<Action>()
        var cost = 0.0
        repeat(MAX_STEPS) {
            val messages = listOf(OpenRouter.message("system", systemPrompt(view, quick))) + history.takeLast(MAX_HISTORY)
            val reply = OpenRouter.parseReply(transport.post(OpenRouter.request(messages, tools = AssistantTools.definitions, maxTokens = 2_000)))
            cost += reply.costUsd ?: 0.0
            history += reply.message
            if (reply.toolCalls.isEmpty()) return Turn(reply.text?.trim().orEmpty(), actions, cost)
            for (call in reply.toolCalls) {
                val result = runCatching { AssistantTools.run(view, call.name, call.arguments) }
                    .getOrElse { e -> AssistantTools.Result(error(e.message ?: e.toString())) }
                result.action?.let { actions += it }
                history += buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", call.id)
                    put("content", result.json.toString())
                }
            }
        }
        return Turn(tr("Bu soruyu yanıtlamak için çok fazla adım gerekti; soruyu daraltıp yeniden deneyin.",
            "Answering this needed too many steps; try a narrower question."), actions, cost)
    }

    companion object {
        const val MAX_STEPS = 6
        /** Uzun sohbette eski mesajlar istekten düşer (ücret ve süre büyümesin). */
        const val MAX_HISTORY = 30

        fun systemPrompt(view: FinanceView, quick: Boolean): String = buildString {
            appendLine("Sen Budget adlı kişisel bütçe uygulamasının asistanısın. Kullanıcıyla Türkçe, kısa ve net konuş.")
            appendLine("Bugün: ${view.today} (${erp.core.text.weekdaysLong[view.today.dayOfWeek.ordinal]}).")
            appendLine("Kurallar:")
            appendLine("- Hiçbir tutarı kendin hesaplama ya da tahmin etme: önce ilgili aracı çağır, aracın verdiği sayıları kullan.")
            appendLine("- Araç sonucunda olmayan bilgi uydurma; veri yoksa söyle.")
            appendLine("- Veri değiştiren araçlar (ekle, değiştir) yalnızca öneri oluşturur; kullanıcı ekranda onaylayınca uygulanır. 'Ekledim' deme, 'onayınıza sundum' de.")
            appendLine("- Kart harcamalarında tutar artı, iadeler eksidir. Tutarları 1.234,56 TL biçiminde yaz.")
            appendLine("- Yatırım tavsiyesi verme. Borç ve bütçe konusunda somut, rakamlara dayalı öneriler verebilirsin.")
            appendLine("- Kartlar: " + view.cardKeys.joinToString { (k, n) -> "$n [$k]" }.ifEmpty { "kayıtlı kart yok" })
            if (quick) {
                appendLine("ŞU AN HIZLI GİRİŞ MODUNDASIN: kullanıcının yazdığı kaydı (harcama, abonelik, fatura, gelir) uygun ekleme aracıyla öner.")
                appendLine("Soru sorma; tarih yoksa bugün, kart söylenmediyse ve nakit denmediyse nakit harcama say. Birden çok kayıt varsa hepsini öner. Sonra tek cümleyle özetle.")
            }
        }

        private fun error(message: String) = buildJsonObject { put("hata", message) }
    }
}

/** Asistanın araçları: tanımlar (JSON şeması) ve uygulamaları. */
object AssistantTools {
    class Result(val json: JsonObject, val action: Action? = null)

    private fun tool(name: String, description: String, vararg props: Pair<String, JsonObject>, required: List<String> = props.map { it.first }) = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", JsonObject(props.toMap()))
                put("required", JsonArray(required.map(::JsonPrimitive)))
            })
        })
    }

    private fun s(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
    private fun i(d: String) = buildJsonObject { put("type", "integer"); put("description", d) }
    private fun e(d: String, values: List<String>) = buildJsonObject { put("type", "string"); put("description", d); put("enum", JsonArray(values.map(::JsonPrimitive))) }
    private val categories = SpendCategory.entries.map { it.name }

    val definitions: List<JsonObject> = listOf(
        tool("genel_durum", "Kartların güncel borçları, son ödeme tarihleri, ödeme durumları ve bu ayın bütçe özeti."),
        tool("harcamalar", "Bir tarih aralığındaki harcamaların toplamı, kategori ve işyeri kırılımı ve en büyük işlemler. İsteğe bağlı kategori, işyeri ya da kart süzgeci.",
            "baslangic" to s("YYYY-MM-DD, dahil"), "bitis" to s("YYYY-MM-DD, dahil"),
            "kategori" to e("İsteğe bağlı", categories), "isyeri" to s("İsteğe bağlı: işyeri adının bir parçası"), "kart" to s("İsteğe bağlı: kart anahtarı"),
            required = listOf("baslangic", "bitis")),
        tool("islem_ara", "Açıklamasında ya da işyeri adında metin geçen işlemleri listeler (en yeni 40).",
            "metin" to s("Aranacak metin"), "baslangic" to s("İsteğe bağlı YYYY-MM-DD"), "bitis" to s("İsteğe bağlı YYYY-MM-DD"), required = listOf("metin")),
        tool("butce", "Bir ayın bütçe planı: gelir, sabit giderler (abonelik, fatura, taksit), harcanan, kalan harcanabilir tutar ve kategori limitleri.",
            "ay" to s("YYYY-MM")),
        tool("aylik_karsilastirma", "Son aylarda kategori bazında aylık harcama (en fazla 12 ay) ve en çok artan işyerleri.",
            "ay_sayisi" to i("Kaç ay geriye (1-12)")),
        tool("yaklasan_odemeler", "Önümüzdeki günlerde ödenecekler: kart son ödemeleri, abonelik yenilemeleri, ödenmemiş faturalar, gelir günleri.",
            "gun" to i("Kaç gün ileriye (1-90)")),
        tool("abonelikler", "Kayıtlı abonelikler, aylık TL karşılıkları, fiyat değişimleri ve son ekstrede çekim kontrolü."),
        tool("taksitler", "Aktif kartlardaki süren taksitler ve kalan taksit borcu."),
        tool("faiz_ve_ucretler", "Son 12 ayda ödenen faiz, vergi ve kart ücretleri; kartların faiz oranları."),
        tool("hedefler", "Satın alma hedefleri: fiyat, biriken, aylık ayrılması gereken ve tahmini tarih."),
        tool("nakit_harcama_ekle", "Nakit harcama kaydı ÖNERİR (kullanıcı onaylayınca eklenir).",
            "tarih" to s("YYYY-MM-DD"), "aciklama" to s("Ne için"), "tutar" to s("TL, ör. 450 ya da 1234,50"), "kategori" to e("Kategori", categories)),
        tool("kart_harcamasi_ekle", "Karta henüz ekstreye girmemiş harcama ÖNERİR (kullanıcı onaylayınca eklenir).",
            "kart" to s("Kart anahtarı, ör. GARANTI-1234; bilinmiyorsa boş"), "tarih" to s("YYYY-MM-DD"), "aciklama" to s("İşyeri / ne için"),
            "tutar" to s("TL"), "kategori" to e("Kategori", categories), required = listOf("tarih", "aciklama", "tutar", "kategori")),
        tool("abonelik_ekle", "Abonelik kaydı ÖNERİR.",
            "ad" to s("Servis adı"), "tutar" to s("Tutar"), "para_birimi" to e("Para birimi", listOf("TRY", "USD", "EUR")),
            "dongu" to e("Ödeme döngüsü", Cycle.entries.map { it.name }), "sonraki_yenileme" to s("YYYY-MM-DD")),
        tool("fatura_ekle", "Fatura kaydı ÖNERİR.",
            "baslik" to s("Ör. Ekim elektrik"), "tur" to e("Tür", BillType.entries.map { it.name }), "tutar" to s("TL"),
            "son_odeme" to s("YYYY-MM-DD"), "odendi" to buildJsonObject { put("type", "boolean"); put("description", "Ödendi mi") }),
        tool("gelir_ekle", "Düzenli aylık gelir (maaş, kira geliri…) ÖNERİR.", "ad" to s("Gelirin adı"), "tutar" to s("TL"), "gun" to i("Ayın kaçında yatıyor (1-31)")),
        tool("kategori_degistir", "Bir işyerinin bütün işlemlerinin kategorisini değiştirmeyi ÖNERİR (sonraki işlemler de).",
            "isyeri" to s("İşlemdeki açıklama ya da işyeri adı"), "kategori" to e("Yeni kategori", categories)),
        tool("butce_limiti", "Bir kategori için aylık harcama limiti koymayı ya da kaldırmayı ÖNERİR.",
            "kategori" to e("Kategori", categories), "tutar" to s("TL; limiti kaldırmak için boş"), required = listOf("kategori")),
    )

    fun run(v: FinanceView, name: String, a: JsonObject): Result = when (name) {
        "genel_durum" -> Result(overview(v))
        "harcamalar" -> Result(spending(v, a))
        "islem_ara" -> Result(search(v, a))
        "butce" -> Result(budget(v, a.str("ay")))
        "aylik_karsilastirma" -> Result(monthly(v, (a.int("ay_sayisi") ?: 6).coerceIn(1, 12)))
        "yaklasan_odemeler" -> Result(upcoming(v, (a.int("gun") ?: 30).coerceIn(1, 90)))
        "abonelikler" -> Result(subscriptions(v))
        "taksitler" -> Result(installments(v))
        "faiz_ve_ucretler" -> Result(creditCost(v))
        "hedefler" -> Result(goals(v))
        else -> propose(v, name, a)
    }

    // ───────────────────────── Okuma araçları

    private fun m(x: Money) = x.format()
    private fun d(x: LocalDate) = x.toString()

    private fun overview(v: FinanceView) = buildJsonObject {
        put("kartlar", buildJsonArray {
            v.latest.forEach { st ->
                add(buildJsonObject {
                    put("kart", v.cardName(st.cardKey())); put("anahtar", st.cardKey())
                    put("ekstre_tarihi", d(st.statementDate)); put("ekstre_borcu", m(st.totalDebt)); put("asgari", m(st.minimumPayment))
                    put("son_odeme", d(st.dueDate)); put("kalan_borc", m(v.remainingDebt(st))); put("sonraki_son_odeme", d(v.nextDue(st)))
                    st.creditLimit?.let { put("limit", m(it)) }; st.availableLimit?.let { put("kullanilabilir_limit", m(it)) }
                    // Ekstreden sonra yapılan harcamalar (güncel hareketler)
                    val live = v.statements.firstOrNull { it.liveOf == st.cardKey() }?.transactions.orEmpty().filter { it.date > st.statementDate }
                    if (live.isNotEmpty()) put("ekstreden_sonraki_harcamalar", m(live.map { it.amount }.sum()))
                })
            }
        })
        put("toplam_kalan_kart_borcu", m(v.latest.map { v.remainingDebt(it) }.sum()))
        put("bu_ay", budget(v, null))
    }

    private fun range(a: JsonObject, v: FinanceView): Pair<LocalDate, LocalDate> {
        val from = DocumentAi.date(a.str("baslangic")) ?: LocalDate(v.today.year, v.today.month, 1)
        val to = DocumentAi.date(a.str("bitis")) ?: v.today
        return from to to
    }

    private fun spending(v: FinanceView, a: JsonObject): JsonObject {
        val (from, to) = range(a, v)
        val cat = a.str("kategori")?.let { n -> SpendCategory.entries.firstOrNull { it.name == n } }
        val merchant = a.str("isyeri")?.let(TrText::fold)
        val card = a.str("kart")
        val rows = v.rows.filter { r ->
            r.tx.date in from..to && r.tx.type in BudgetPlanner.FLEXIBLE_TYPES &&
                (cat == null || r.category == cat) && (card == null || r.cardKey == card) &&
                (merchant == null || merchant in TrText.fold(r.merchant) || merchant in TrText.fold(r.tx.description))
        }
        val cash = erp.core.budget.AssetPlanner.cashSpend(v.data, from, to.plus(DatePeriod(days = 1)))
            .filter { c -> (cat == null || (c.category ?: SpendCategory.OTHER) == cat) && (merchant == null || merchant in TrText.fold(c.note)) && card == null }
        val total = rows.map { it.tx.amount }.sum() + cash.map { it.amount }.sum()
        return buildJsonObject {
            put("aralik", "$from — $to"); put("toplam", m(total)); put("islem_sayisi", rows.size + cash.size)
            put("nakit_harcama", m(cash.map { it.amount }.sum()))
            put("kategoriler", buildJsonObject {
                (rows.groupBy { it.category }.mapValues { (_, l) -> l.map { it.tx.amount }.sum() }.toMutableMap().also { mp ->
                    cash.forEach { c -> val k = c.category ?: SpendCategory.OTHER; mp[k] = (mp[k] ?: Money.ZERO) + c.amount }
                }).entries.sortedByDescending { it.value }.forEach { (c, x) -> put(c.label, m(x)) }
            })
            put("isyerleri", buildJsonObject {
                rows.groupBy { it.merchant }.mapValues { (_, l) -> l.map { it.tx.amount }.sum() }.entries.sortedByDescending { it.value }.take(15)
                    .forEach { (n, x) -> put(n, m(x)) }
            })
            put("en_buyuk_islemler", buildJsonArray {
                rows.sortedByDescending { it.tx.amount }.take(10).forEach { r -> add(rowJson(r)) }
            })
        }
    }

    private fun rowJson(r: FinanceView.Row) = buildJsonObject {
        put("tarih", d(r.tx.date)); put("isyeri", r.merchant); put("tutar", m(r.tx.amount)); put("kart", r.card); put("kategori", r.category.label)
        put("tur", r.tx.type.label)
        r.tx.installment?.let { put("taksit", "${it.current}/${it.total}") }
    }

    private fun search(v: FinanceView, a: JsonObject): JsonObject {
        val q = TrText.fold(a.str("metin").orEmpty())
        val from = DocumentAi.date(a.str("baslangic")); val to = DocumentAi.date(a.str("bitis"))
        val hits = v.rows.filter { r ->
            (from == null || r.tx.date >= from) && (to == null || r.tx.date <= to) &&
                (q in TrText.fold(r.tx.description) || q in TrText.fold(r.merchant))
        }.sortedByDescending { it.tx.date }
        return buildJsonObject {
            put("bulunan", hits.size); put("toplam", m(hits.map { it.tx.amount }.sum()))
            put("islemler", buildJsonArray { hits.take(40).forEach { add(rowJson(it)) } })
        }
    }

    private fun budget(v: FinanceView, month: String?): JsonObject {
        val day = month?.let { runCatching { LocalDate.parse("$it-01") }.getOrNull() } ?: v.today
        val p = BudgetPlanner.plan(day, v.data, v.statements, v.latest, now = v.today, fx = v.fx)
        return buildJsonObject {
            put("ay", "${p.month.year}-${(p.month.month.ordinal + 1).toString().padStart(2, '0')}")
            put("gelir", m(p.income)); put("abonelikler", m(p.subscriptions)); put("faturalar", m(p.bills)); put("taksitler", m(p.installments))
            put("hedeflere_ayrilan", m(p.goals)); put("toplam_harcanan", m(p.spent)); put("serbest_harcanan", m(p.flexibleSpent))
            put("kalan_harcanabilir", m(p.leftToSpend))
            put("kategoriler", buildJsonObject {
                p.spentByCategory.entries.sortedByDescending { it.value }.forEach { (c, x) ->
                    put(c.label, p.limits[c]?.let { "${m(x)} / limit ${m(it)}" + if (x > it) " (AŞILDI)" else "" } ?: m(x))
                }
            })
            if (p.missingRates.isNotEmpty()) put("not", "Kuru girilmemiş döviz abonelikleri toplamda yok: ${p.missingRates.joinToString()}")
        }
    }

    private fun monthly(v: FinanceView, months: Int): JsonObject {
        val data = Stats.monthly(v.statements, v.data.categoryRules, v.data.cash).takeLast(months)
        val thisMonth = Stats.monthOf(v.today)
        return buildJsonObject {
            put("aylar", buildJsonArray {
                data.forEach { (mo, byCat) ->
                    add(buildJsonObject {
                        put("ay", "${mo.year}-${(mo.month.ordinal + 1).toString().padStart(2, '0')}")
                        put("toplam", m(byCat.values.sum()))
                        byCat.entries.sortedByDescending { it.value }.take(8).forEach { (c, x) -> put(c.label, m(x)) }
                    })
                }
            })
            put("bu_ay_en_cok_artan_isyerleri", buildJsonArray {
                Stats.risingMerchants(v.statements, thisMonth, v.data.merchantAliases).forEach { c ->
                    add(buildJsonObject { put("isyeri", c.name); put("bu_ay", m(c.current)); put("gecen_ay", m(c.previous)) })
                }
            })
        }
    }

    private fun upcoming(v: FinanceView, days: Int): JsonObject {
        val until = v.today.plus(DatePeriod(days = days))
        data class Item(val date: LocalDate, val what: String, val amount: String)
        val items = mutableListOf<Item>()
        v.latest.forEach { st ->
            val due = v.nextDue(st)
            if (due <= until) {
                val owed = if (due == st.dueDate) m(v.remainingDebt(st)) else tr("sonraki ekstre (henüz kesilmedi)", "next statement (not issued yet)")
                items += Item(due, tr("${v.cardName(st.cardKey())} kart son ödemesi", "${v.cardName(st.cardKey())} card due"), owed)
            }
        }
        v.data.subscriptions.filter { it.active }.forEach { s ->
            val next = s.nextRenewal(v.today)
            if (next <= until && (s.trialEnd == null || s.trialEnd <= next)) items += Item(next, tr("${s.name} aboneliği", "${s.name} subscription"), s.amount.formatIn(s.currency))
            s.trialEnd?.takeIf { it in v.today..until }?.let { items += Item(it, tr("${s.name} denemesi bitiyor", "${s.name} trial ends"), m(s.amount)) }
        }
        v.data.bills.filter { !it.isPaid && it.dueDate in v.today..until }.forEach { b -> items += Item(b.dueDate, tr("${b.title} faturası", "${b.title} bill"), m(b.myShare())) }
        v.data.incomes.filter { it.active }.forEach { inc ->
            val next = erp.core.budget.CardSchedule.nextDay(v.today.plus(DatePeriod(days = -1)), inc.day)
            if (next <= until) items += Item(next, tr("${inc.name} (gelir)", "${inc.name} (income)"), m(inc.amount))
        }
        return buildJsonObject {
            put("aralik", "${v.today} — $until")
            put("odemeler", buildJsonArray {
                items.sortedBy { it.date }.forEach { add(buildJsonObject { put("tarih", d(it.date)); put("gun_kaldi", v.today.daysUntil(it.date)); put("ne", it.what); put("tutar", it.amount) }) }
            })
        }
    }

    private fun subscriptions(v: FinanceView) = buildJsonObject {
        val subs = v.data.subscriptions
        put("aylik_toplam_tl", m(subs.filter { it.active }.mapNotNull { v.fx(it.monthlyAmount, it.currency) }.sum()))
        put("abonelikler", buildJsonArray {
            subs.forEach { s ->
                add(buildJsonObject {
                    put("ad", s.name); put("tutar", s.amount.formatIn(s.currency)); put("dongu", s.cycle.label)
                    put("aktif", s.active); put("sonraki_yenileme", d(s.nextRenewal(v.today)))
                    v.fx(s.monthlyAmount, s.currency)?.let { put("aylik_tl", m(it)) }
                    s.priceChangePercent?.let { put("fiyat_degisimi_yuzde", (kotlin.math.round(it * 10) / 10).toString()) }
                    ChargeCheck.check(s, v.statements)?.let { c ->
                        put("son_ekstre_kontrolu", when (c.result) {
                            ChargeCheck.Result.OK -> "çekilmiş"
                            ChargeCheck.Result.MISSING -> "son dönemde çekilmemiş"
                            ChargeCheck.Result.DOUBLE -> "${c.count} kez çekilmiş"
                        })
                    }
                })
            }
        })
    }

    private fun installments(v: FinanceView) = buildJsonObject {
        val rows = v.latest.flatMap { st -> st.transactions.filter { it.installment != null && it.type == TxType.PURCHASE }.map { st to it } }
        put("bu_ay_odenecek_taksit", m(v.latest.map { st -> st.monthlyInstallmentTotal ?: BudgetPlanner.installmentLoad(st, BudgetPlanner.firstOfMonth(v.today)) }.sum()))
        put("taksitler", buildJsonArray {
            rows.forEach { (st, t) ->
                val i = t.installment!!
                add(buildJsonObject {
                    put("kart", v.cardName(st.cardKey())); put("isyeri", v.merchantName(t.description)); put("taksit", "${i.current}/${i.total}")
                    put("aylik", m(t.amount)); put("kalan_taksit_sayisi", i.remaining); put("kalan_tutar", m(t.amount * i.remaining))
                })
            }
        })
    }

    private fun creditCost(v: FinanceView) = buildJsonObject {
        val byMonth = Stats.creditCostByMonth(v.statements.filter { it.liveOf == null }).takeLast(12)
        put("aylik_faiz_vergi_ucret", buildJsonObject { byMonth.forEach { (mo, x) -> put("${mo.year}-${(mo.month.ordinal + 1).toString().padStart(2, '0')}", m(x)) } })
        put("son_12_ay_toplam", m(byMonth.map { it.second }.sum()))
        put("kart_oranlari", buildJsonArray {
            v.latest.forEach { st ->
                st.rates?.let { r -> add(buildJsonObject { put("kart", v.cardName(st.cardKey())); put("aylik_alisveris_faizi_yuzde", r.purchaseMonthly.toString()) }) }
            }
        })
    }

    private fun goals(v: FinanceView) = buildJsonObject {
        put("hedefler", buildJsonArray {
            GoalPlanner.sorted(v.data.goals.filter { it.isOpen }, v.today).forEach { g ->
                add(buildJsonObject {
                    put("ad", g.name); put("fiyat", m(g.price)); put("biriken", m(g.saved)); put("kalan", m(g.remaining))
                    g.targetDate?.let { put("hedef_tarih", d(it)) }
                    GoalPlanner.monthlyNeed(g, v.today)?.let { put("aylik_ayrilmasi_gereken", m(it)) }
                    GoalPlanner.eta(g, v.today)?.let { put("tahmini_tarih", d(it)) }
                    if (GoalPlanner.behind(g, v.today)) put("geride", true)
                })
            }
        })
    }

    // ───────────────────────── Öneri araçları

    private fun amount(a: JsonObject, key: String): Money? = a.str(key)?.let { parseUserAmount(it) ?: DocumentAi.money(it)?.abs() }?.takeIf { !it.isZero }
    private fun category(a: JsonObject) = a.str("kategori")?.let { n -> SpendCategory.entries.firstOrNull { it.name == n } }

    private fun propose(v: FinanceView, name: String, a: JsonObject): Result {
        val action: Action = when (name) {
            "nakit_harcama_ekle" -> Action.CashSpend(DocumentAi.date(a.str("tarih")) ?: v.today, a.str("aciklama") ?: tr("Harcama", "Spending"),
                amount(a, "tutar") ?: return bad("tutar"), category(a))
            "kart_harcamasi_ekle" -> {
                val key = a.str("kart")?.let { k -> v.cardKeys.firstOrNull { it.first.equals(k, true) || TrText.fold(it.second) == TrText.fold(k) }?.first }
                Action.CardSpend(key, key?.let(v.cardName), DocumentAi.date(a.str("tarih")) ?: v.today, a.str("aciklama") ?: tr("Harcama", "Spending"),
                    amount(a, "tutar") ?: return bad("tutar"), category(a))
            }
            "abonelik_ekle" -> Action.AddSubscription(a.str("ad") ?: return bad("ad"), amount(a, "tutar") ?: return bad("tutar"),
                Currency.entries.firstOrNull { it.name == a.str("para_birimi") } ?: Currency.TRY,
                Cycle.entries.firstOrNull { it.name == a.str("dongu") } ?: Cycle.MONTHLY,
                DocumentAi.date(a.str("sonraki_yenileme")) ?: v.today)
            "fatura_ekle" -> Action.AddBill(a.str("baslik") ?: return bad("baslik"), BillType.entries.firstOrNull { it.name == a.str("tur") } ?: BillType.OTHER,
                amount(a, "tutar") ?: return bad("tutar"), DocumentAi.date(a.str("son_odeme")) ?: v.today, a.bool("odendi"))
            "gelir_ekle" -> Action.AddIncome(a.str("ad") ?: return bad("ad"), amount(a, "tutar") ?: return bad("tutar"), (a.int("gun") ?: 1).coerceIn(1, 31))
            "kategori_degistir" -> Action.SetCategory(a.str("isyeri") ?: return bad("isyeri"), category(a) ?: return bad("kategori"))
            "butce_limiti" -> Action.SetBudget(category(a) ?: return bad("kategori"), amount(a, "tutar"))
            else -> return Result(buildJsonObject { put("hata", "Bilinmeyen araç: $name") })
        }
        return Result(buildJsonObject { put("durum", "Öneri kullanıcının onayına sunuldu (henüz uygulanmadı)"); put("oneri", action.summary) }, action)
    }

    private fun bad(field: String) = Result(buildJsonObject { put("hata", "Eksik ya da geçersiz alan: $field") })

    /** İşyeri anahtarı (kategori kuralları bununla saklanır). */
    fun merchantKey(text: String) = Categorizer.merchantKey(text)
}
