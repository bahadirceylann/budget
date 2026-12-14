package erp.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import erp.core.ai.Action
import erp.core.ai.Assistant
import erp.core.ai.FinanceView
import erp.core.ai.MonthlyDigest
import erp.core.budget.Categorizer
import erp.core.analysis.MerchantNormalizer
import erp.core.budget.Bill
import erp.core.budget.CashEntry
import erp.core.budget.CashKind
import erp.core.budget.Income
import erp.core.budget.ME
import erp.core.budget.SpendCategory
import erp.core.budget.Subscription
import erp.core.budget.cardKey
import erp.core.budget.newId
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.text.TrText
import erp.core.text.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

/**
 * Asistan sohbetinin bu açılıştaki durumu: ekrandaki mesajlar ve modele giden geçmiş. Cihazda saklanmaz;
 * uygulama kapanınca sohbet biter (veriler zaten her soruda araçlarla yeniden okunur).
 */
class AssistantSession {
    enum class CardState { PENDING, APPLIED, REJECTED }

    /** Asistanın önerdiği bir değişiklik: kullanıcı "Uygula" demeden hiçbir şey kaydedilmez. */
    class ActionCard(val action: Action) {
        var state by mutableStateOf(CardState.PENDING)
    }

    data class Message(val fromUser: Boolean, val text: String, val cards: List<ActionCard> = emptyList(), val error: Boolean = false)

    val messages = mutableStateListOf<Message>()
    val history = mutableListOf<JsonObject>()
    var busy by mutableStateOf(false)
    var spentUsd by mutableStateOf(0.0)
    internal val scope = MainScope()

    fun clear() {
        messages.clear()
        history.clear()
    }
}

/** Araçların ve aylık özetin okuduğu, bu anki verinin salt okunur görünümü. */
fun AppState.financeView(): FinanceView =
    FinanceView(today, statements.toList(), latest, data, ::cardNameOf, ::nextDue, ::toTry)

/** Pencereleri sırayla açar: biri kapanınca sıradaki gelir ([App] içindeki gözlemci). */
fun AppState.showDialogs(list: List<Dialog>) {
    if (list.isEmpty()) return
    pendingDialogs.addAll(list)
    if (dialog == null) dialog = pendingDialogs.removeFirst()
}

/**
 * Yapay zekânın sadeleştirdiği işyeri adlarını kaydeder. Kullanıcının verdiği adlara dokunulmaz; cihazdaki
 * sadeleştirmeyle aynı olanlar yazılmaz.
 */
fun AppState.applyMerchantNames(names: Map<String, String>) {
    val fresh = names.mapNotNull { (desc, name) ->
        val key = Categorizer.merchantKey(desc)
        val clean = name.trim()
        if (key.isBlank() || clean.isEmpty() || clean.length > 60 || key in data.merchantAliases) null
        else if (TrText.fold(clean) == TrText.fold(MerchantNormalizer.normalize(desc))) null
        else key to clean
    }.toMap()
    if (fresh.isNotEmpty()) update { d -> d.copy(merchantAliases = fresh + d.merchantAliases) }
}

/** Asistana mesaj gönderir; yanıt ve önerdiği değişiklikler sohbete eklenir. [quick]: doğal dille hızlı giriş. */
fun AppState.askAssistant(text: String, quick: Boolean = false) {
    val s = assistant
    val service = ai
    val clean = text.trim()
    if (clean.isEmpty() || s.busy) return
    s.messages += AssistantSession.Message(fromUser = true, text = clean)
    if (service == null || !service.hasKey) {
        s.messages += AssistantSession.Message(false, tr("Asistan için önce Ayarlar › Yapay zekâ bölümünden OpenRouter anahtarını girin.",
            "First enter your OpenRouter key in Settings › AI to use the assistant."), error = true)
        return
    }
    s.busy = true
    s.scope.launch {
        try {
            val turn = Assistant(service.transport).send(financeView(), s.history, clean, quick)
            service.record(turn.costUsd)
            s.spentUsd += turn.costUsd
            s.messages += AssistantSession.Message(false, turn.text, turn.actions.map(AssistantSession::ActionCard))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            s.messages += AssistantSession.Message(false, e.message ?: e.toString(), error = true)
        } finally {
            s.busy = false
        }
    }
}

/** Onaylanan öneriyi uygular. Başarılıysa true. */
fun AppState.applyAction(a: Action): Boolean = runCatching {
    when (a) {
        is Action.CashSpend -> addCashSpend(a.date, a.description, a.amount, a.category)
        is Action.CardSpend -> {
            val known = latestAll.map { it.cardKey() }
            val key = a.cardKey?.takeIf { it in known } ?: prefs.get(QUICK_CARD)?.takeIf { it in known } ?: latest.maxByOrNull { it.statementDate }?.cardKey()
            if (key == null) addCashSpend(a.date, a.description, a.amount, a.category)
            else addLiveTransactions(key, listOf(StatementTransaction(a.date, a.description, a.amount, TxType.PURCHASE, bankCategory = a.category?.name)))
        }
        is Action.AddSubscription -> saveSubscription(
            Subscription(newId(), a.name, a.amount, a.currency, a.cycle, renewalAnchor = a.nextRenewal),
            tr("${a.name} aboneliği eklendi", "${a.name} subscription added"),
        )
        is Action.AddBill -> saveBill(
            Bill(newId(), a.title, a.type, a.amount, LocalDate(a.dueDate.year, a.dueDate.month, 1), a.dueDate,
                paidDate = if (a.paid) today else null, paidBy = if (a.paid) ME else null),
            tr("${a.title} faturası eklendi", "${a.title} bill added"),
        )
        is Action.AddIncome -> saveIncome(Income(newId(), a.name, a.amount, a.day.coerceIn(1, 31)), tr("${a.name} eklendi", "${a.name} added"))
        is Action.SetCategory -> setCategoryRule(a.merchant, a.category)
        is Action.SetBudget -> setBudget(a.category, a.amount)
    }
}.onFailure { notify(tr("Uygulanamadı: ${it.message}", "Could not apply: ${it.message}")) }.isSuccess

private fun AppState.addCashSpend(date: LocalDate, description: String, amount: erp.core.model.Money, category: SpendCategory?) =
    update(tr("$description nakit harcaması eklendi (${amount.format()})", "$description added as cash spending (${amount.format()})")) { d ->
        d.copy(cash = d.cash + CashEntry(newId(), date, CashKind.SPEND, amount, description, category ?: SpendCategory.OTHER))
    }

/** Asistanın verdiği işyeri adını (görünen ad) işlemlerdeki işyeri anahtarına çevirip kuralı kaydeder. */
private fun AppState.setCategoryRule(merchant: String, category: SpendCategory) {
    val q = TrText.fold(merchant)
    val descriptions = statements.asSequence().flatMap { it.transactions.asSequence() }.map { it.description }
    val key = descriptions.firstOrNull { TrText.fold(merchantName(it)) == q }?.let(Categorizer::merchantKey)
        ?: descriptions.firstOrNull { q in TrText.fold(it) || q in TrText.fold(merchantName(it)) }?.let(Categorizer::merchantKey)
        ?: Categorizer.merchantKey(merchant)
    update(tr("$merchant → ${category.label} (aynı işyerinin tüm işlemleri)", "$merchant → ${category.label} (all transactions from this merchant)")) { d ->
        d.copy(categoryRules = d.categoryRules + (key to category))
    }
}

/** Genel bakıştaki aylık özet ve uyarılar (cihazda hesaplanır, ücretsiz). */
fun AppState.monthlyDigest(): MonthlyDigest.Digest = MonthlyDigest.compute(financeView())
