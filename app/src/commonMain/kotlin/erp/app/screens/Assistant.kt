package erp.app.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import erp.app.AiService
import erp.app.AppState
import erp.app.AssistantSession
import erp.app.Screen
import erp.app.applyAction
import erp.app.askAssistant
import erp.app.monthlyDigest
import erp.app.ui.*
import erp.core.ai.DocumentAi
import erp.core.ai.MonthlyDigest
import erp.core.budget.CashEntry
import erp.core.budget.CashKind
import erp.core.budget.SpendCategory
import erp.core.budget.newId
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.parse.StoredStatementParser
import erp.core.text.tr
import kotlinx.coroutines.launch

/**
 * Yapay zekâ asistanı: verileriniz hakkında soru sorun ("bu ay markete ne kadar harcadım?") ya da doğal dille kayıt
 * isteyin ("dün 250 TL benzin aldım"). Asistan verileri araçlarla okur; değişiklikleri yalnızca önerir, siz
 * "Uygula" deyince kaydedilir.
 */
@Composable
fun AssistantScreen(state: AppState) {
    val s = state.assistant
    val ai = state.ai
    val compact = LocalCompact.current
    val side = if (compact) 16.dp else 32.dp
    val list = rememberLazyListState()
    LaunchedEffect(s.messages.size, s.busy) { if (s.messages.isNotEmpty()) list.animateScrollToItem(s.messages.size + (if (s.busy) 1 else 0)) }

    Column(Modifier.fillMaxSize().imePadding().padding(start = side, end = side, top = if (compact) 8.dp else 18.dp, bottom = if (compact) 12.dp else 20.dp)) {
        if (!compact) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Screen.ASSISTANT.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(tr("Verileriniz hakkında sorun ya da \"dün 250 TL benzin aldım\" gibi yazın", "Ask about your data or write things like \"spent 250 TL on fuel yesterday\""),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.messages.isNotEmpty()) ActionChip(Ico.Refresh, tr("Yeni sohbet", "New chat"), { s.clear() })
        } else if (s.messages.isNotEmpty()) Row { Spacer(Modifier.weight(1f)); ActionChip(Ico.Refresh, tr("Yeni sohbet", "New chat"), { s.clear() }) }
        Spacer(Modifier.height(12.dp))

        if (ai == null || !ai.hasKey) {
            Panel { AiKeySection(state) }
            return@Column
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                if (s.messages.isEmpty()) Suggestions(state)
            }
            itemsIndexed(s.messages) { _, m -> MessageBubble(state, m) }
            if (s.busy) item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(tr("Düşünüyor…", "Thinking…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        var text by remember { mutableStateOf("") }
        val send = { if (text.isNotBlank() && !s.busy) { state.askAssistant(text); text = "" } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuickField(text, { text = it }, tr("Bir şey sorun ya da kaydettirin…", "Ask something or record an expense…"), onSubmit = send,
                modifier = Modifier.weight(1f), leading = Ico.Sparkle)
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = send, enabled = text.isNotBlank() && !s.busy) { Text(tr("Gönder", "Send")) }
        }
        if (s.spentUsd > 0) Hint(tr("Bu sohbetin maliyeti: ${AiService.costText(s.spentUsd)}", "This chat cost: ${AiService.costText(s.spentUsd)}"), Modifier.padding(top = 6.dp, start = 4.dp))
    }
}

@Composable
private fun Suggestions(state: AppState) {
    val examples = listOf(
        tr("Bu ay en çok nereye harcadım?", "Where did I spend the most this month?"),
        tr("Geçen aya göre markette ne değişti?", "How did groceries change vs last month?"),
        tr("Önümüzdeki iki hafta neler ödeyeceğim?", "What do I have to pay in the next two weeks?"),
        tr("Bu yıl ne kadar faiz ve ücret ödedim?", "How much interest and fees did I pay this year?"),
        tr("Dün 250 TL benzin aldım", "I bought fuel for 250 TL yesterday"),
        tr("Netflix aboneliği ekle, ayda 229 TL, her ayın 5'i", "Add Netflix, 229 TL a month, on the 5th"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint(tr("Örnekler", "Examples"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            examples.forEach { e -> AssistChip({ state.askAssistant(e) }, label = { Text(e) }) }
        }
    }
}

@Composable
private fun MessageBubble(state: AppState, m: AssistantSession.Message) {
    val mine = m.fromUser
    val bg = when {
        mine -> MaterialTheme.colorScheme.primaryContainer
        m.error -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 640.dp).clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp)) {
            if (m.text.isNotBlank()) SelectionContainer { Text(m.text) }
            m.cards.forEach { c -> ActionCardView(state, c) }
        }
    }
}

@Composable
private fun ActionCardView(state: AppState, c: AssistantSession.ActionCard) {
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).padding(10.dp)) {
        Text(c.action.summary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        when (c.state) {
            AssistantSession.CardState.PENDING -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip(Ico.Check, tr("Uygula", "Apply"), { if (state.applyAction(c.action)) c.state = AssistantSession.CardState.APPLIED }, filled = true)
                ActionChip(Ico.Close, tr("Vazgeç", "Dismiss"), { c.state = AssistantSession.CardState.REJECTED })
            }
            AssistantSession.CardState.APPLIED -> Pill(tr("Uygulandı", "Applied"), Semantic.positive, Ico.Check)
            AssistantSession.CardState.REJECTED -> Pill(tr("Uygulanmadı", "Dismissed"), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Ayarlar'daki (ve anahtar yokken asistan sayfasındaki) OpenRouter anahtarı bölümü. */
@Composable
fun AiKeySection(state: AppState, showTitle: Boolean = true) {
    val ai = state.ai ?: return Text(tr("Bu sürümde yapay zekâ yok.", "AI is not available in this build."))
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    if (showTitle) SectionTitle(tr("Yapay zekâ", "AI"), icon = Ico.Sparkle)
    Text(tr(
        "Ekstre PDF'leri, ekran görüntüleri ve fişler ${AiService.model} modeliyle okunur; asistan ve aylık yorum da bu anahtarı kullanır. " +
            "Belgeler OpenRouter üzerinden gönderilir, saklanmaması istenir. Bir ekran görüntüsü yaklaşık 0,1 sent, tam bir ekstre yaklaşık 1 sent tutar.",
        "Statement PDFs, screenshots and receipts are read with ${AiService.model}; the assistant and the monthly comment use the same key. " +
            "Documents are sent through OpenRouter with data retention turned off. A screenshot costs about 0.1 cent, a full statement about 1 cent.",
    ), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(10.dp))
    if (ai.hasKey) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Anahtar kayıtlı ${ai.maskedKey}", "Key saved ${ai.maskedKey}"), Semantic.positive, Ico.Check)
            ActionChip(Ico.Trash, tr("Anahtarı sil", "Remove key"), {
                runCatching { ai.setKey(null) }.onFailure { state.notify(tr("Silinemedi: ${it.message}", "Could not remove: ${it.message}")) }
            })
        }
        if (ai.spentUsd > 0) Hint(tr("Bu açılışta harcanan: ${AiService.costText(ai.spentUsd)}", "Spent since launch: ${AiService.costText(ai.spentUsd)}"), Modifier.padding(top = 6.dp))
    } else {
        val field = androidx.compose.foundation.text.input.rememberTextFieldState()
        LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { input = it.trim(); error = null } }
        OutlinedSecureTextField(field, Modifier.fillMaxWidth(),
            label = { Text(tr("OpenRouter anahtarı (sk-or-…)", "OpenRouter key (sk-or-…)")) },
            isError = error != null, supportingText = error?.let { e -> { Text(e) } })
        Spacer(Modifier.height(6.dp))
        ActionChip(Ico.Check, tr("Kaydet", "Save"), {
            if (!AiService.looksLikeKey(input)) error = tr("Bu bir OpenRouter anahtarına benzemiyor (sk-or- ile başlar).", "This doesn't look like an OpenRouter key (starts with sk-or-).")
            else runCatching { ai.setKey(input) }
                .onSuccess { field.edit { replace(0, length, "") }; state.notify(tr("Anahtar bu cihazda şifreli olarak saklandı", "Key stored encrypted on this device")) }
                .onFailure { error = tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}") }
        }, filled = true)
        Hint(tr("Anahtar yalnızca bu cihazda, şifreli durur; yedeğe girmez. openrouter.ai › Keys bölümünden alınır.",
            "The key stays encrypted on this device only and is not included in backups. Get one at openrouter.ai › Keys."), Modifier.padding(top = 6.dp))
    }
}

/** Genel bakıştaki aylık özet: cihazda hesaplanan uyarılar ve isteğe bağlı yapay zekâ yorumu. */
@Composable
fun DigestPanel(state: AppState, modifier: Modifier = Modifier) {
    val digest = remember(state.language, state.data, state.statementRevision, state.today) { runCatching { state.monthlyDigest() }.getOrNull() } ?: return
    val ai = state.ai
    if (digest.alerts.isEmpty() && (ai == null || !ai.hasKey)) return
    var comment by remember(digest) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Panel(modifier) {
        SectionTitle(tr("Bu ayın özeti", "This month"), icon = Ico.Sparkle) {
            if (ai != null && ai.hasKey && comment == null) ActionChip(Ico.Sparkle, if (busy) tr("Yazılıyor…", "Writing…") else tr("Yorumla", "Comment"), {
                if (!busy) scope.launch {
                    busy = true
                    runCatching { MonthlyDigest.narrate(ai.transport, digest) }
                        .onSuccess { (text, cost) -> ai.record(cost); comment = text }
                        .onFailure { state.notify(it.message ?: it.toString()) }
                    busy = false
                }
            })
        }
        digest.alerts.take(8).forEach { a ->
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                Icon(if (a.level == MonthlyDigest.Level.WARN) Ico.Alert else Ico.Info, null, Modifier.size(16.dp).padding(top = 2.dp),
                    tint = if (a.level == MonthlyDigest.Level.WARN) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(a.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (digest.alerts.isEmpty()) Text(tr("Bu ay dikkat edilecek bir şey yok.", "Nothing to watch this month."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        comment?.let { Text(it, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Yapay zekânın okuduğu, toplamı tutmayan ya da eksik alanı olan ekstre: bakıp kaydetmek kullanıcının kararı. */
@Composable
fun AiStatementDialog(state: AppState, fileName: String, reading: DocumentAi.Reading, onClose: () -> Unit) {
    val st = reading.statement ?: return onClose()
    FormDialog(tr("Ekstreyi kontrol edin", "Check the statement"), onClose, onConfirm = {
        runCatching { state.store.restore(StoredStatementParser.write(st)) ?: error(tr("ekstre kaydedilemedi", "statement could not be saved")) }
            .onSuccess { saved -> state.addAll(listOf(saved)); state.notify(tr("Ekstre yüklendi: ${state.cardName(saved)} · ${saved.statementDate.monthLabel()}", "Statement imported: ${state.cardName(saved)} · ${saved.statementDate.monthLabel()}")) }
            .onFailure { state.notify(tr("Kaydedilemedi: ${it.message}", "Could not save: ${it.message}")) }
        onClose()
    }, confirmEnabled = true, confirmText = tr("Yine de kaydet", "Save anyway"), icon = Ico.Alert) {
        Text(fileName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        KeyValue(tr("Kart", "Card"), "${st.bank.displayName} •${st.cardLast4}")
        KeyValue(tr("Kesim / son ödeme", "Statement / due"), "${st.statementDate.short()} / ${st.dueDate.short()}")
        KeyValue(tr("Dönem borcu", "Statement balance"), st.totalDebt.fmt(), bold = true)
        KeyValue(tr("Asgari ödeme", "Minimum payment"), st.minimumPayment.fmt())
        KeyValue(tr("İşlem", "Transactions"), st.transactions.size.toString())
        reading.check?.takeIf { !it.ok }?.let { c ->
            Spacer(Modifier.height(8.dp))
            Text(tr(
                "Satırların toplamı ekstrenin yazdığı borçla tutmuyor: hesaplanan ${c.computed.fmt()}, fark ${c.difference.fmt()}. Bir işlem eksik ya da yanlış okunmuş olabilir; kaydedip İşlemler'de kontrol edebilir ya da dosyayı yeniden deneyebilirsiniz.",
                "The lines don't add up to the statement balance: computed ${c.computed.fmt()}, difference ${c.difference.fmt()}. A transaction may be missing or misread; you can save and check it in Transactions, or try the file again.",
            ), color = Semantic.warning)
        }
        reading.warnings.forEach { Text("• $it", color = Semantic.warning, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** Fiş ya da fatura fotoğrafından okunan harcamalar: nakit ya da seçilen karta eklenir. */
@Composable
fun ReceiptsDialog(state: AppState, items: List<DocumentAi.Tx>, onClose: () -> Unit) {
    val cards = remember(state.statementRevision) { state.quickExpenseCards() }
    // null: nakit
    var target by remember { mutableStateOf<String?>(null) }
    FormDialog(tr("Fişten harcama ekle", "Add from receipt"), onClose, onConfirm = {
        val card = target
        if (card == null) state.update(tr("${items.size} harcama nakit olarak eklendi", "${items.size} expenses added as cash")) { d ->
            d.copy(cash = d.cash + items.map { r ->
                CashEntry(newId(), r.tx.date, CashKind.SPEND, r.tx.amount.abs(), r.merchant ?: r.tx.description, r.category ?: SpendCategory.OTHER)
            })
        } else state.addLiveTransactions(card, items.map { r ->
            StatementTransaction(r.tx.date, r.merchant ?: r.tx.description, r.tx.amount.abs(), TxType.PURCHASE, bankCategory = r.category?.name)
        })
        onClose()
    }, confirmEnabled = items.isNotEmpty(), confirmText = tr("Ekle", "Add"), icon = Ico.Receipt) {
        items.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.merchant ?: r.tx.description, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(r.tx.date.short(), r.category?.label).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(r.tx.amount.abs().fmt(), fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(10.dp))
        Hint(tr("Nasıl ödendi?", "How was it paid?"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(target == null, { target = null }, label = { Text(tr("Nakit", "Cash")) })
            cards.forEach { (k, name) -> FilterChip(target == k, { target = k }, label = { Text(name) }) }
        }
    }
}
