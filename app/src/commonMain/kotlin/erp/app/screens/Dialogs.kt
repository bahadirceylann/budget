package erp.app.screens

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.Screen
import erp.app.id
import erp.app.ui.*
import erp.core.io.CsvImport
import erp.core.model.Money
import erp.core.model.TxType

/** Kart ödemesi: ekstre kesildikten sonra yapılan ödemeyi kaydeder (tam / asgari / tutar). */
@Composable
fun CardPayDialog(state: AppState, statementId: String, onClose: () -> Unit) {
    val st = state.statements.firstOrNull { it.id() == statementId } ?: return onClose()
    val status = state.paymentStatus(st)
    var text by remember { mutableStateOf(status.remaining.input()) }
    val amount = parseMoneyInput(text)
    val accounts = state.data.accounts.filter { it.currency == erp.core.budget.Currency.TRY && it.kind != erp.core.budget.AccountKind.INVESTMENT }
    var from by remember { mutableStateOf(accounts.firstOrNull { it.kind == erp.core.budget.AccountKind.CHECKING }?.id) }
    FormDialog(
        tr("${state.cardName(st)} ödemesi", "${state.cardName(st)} payment"), onClose,
        onConfirm = { state.addCardPayment(st, amount!!, from); onClose() },
        confirmEnabled = amount != null && !amount.isZero, confirmText = tr("Ödemeyi kaydet", "Save payment"), icon = Ico.Card,
    ) {
        KeyValue(tr("Ekstre borcu (${st.statementDate.short()})", "Statement balance (${st.statementDate.short()})"), st.totalDebt.fmt())
        KeyValue(tr("Asgari ödeme", "Minimum payment"), st.minimumPayment.fmt())
        if (!status.paid.isZero) KeyValue(tr("Daha önce kaydedilen", "Recorded earlier"), status.paid.fmt(), Semantic.positive)
        KeyValue(tr("Kalan", "Remaining"), status.remaining.fmt(), bold = true)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(amount == status.remaining, { text = status.remaining.input() }, label = { Text(tr("Tamamı", "Full amount")) })
            val minLeft = (st.minimumPayment - status.paid).takeIf { !it.isNegative && !it.isZero }
            if (minLeft != null) FilterChip(amount == minLeft, { text = minLeft.input() }, label = { Text(tr("Asgari (${minLeft.fmt()})", "Minimum (${minLeft.fmt()})")) })
        }
        FormField(tr("Ödenen tutar (TL)", "Amount paid (TL)"), text, { text = it }, Modifier.fillMaxWidth(), error = text.isNotEmpty() && amount == null)
        if (accounts.isNotEmpty()) ChipSelector(tr("Hangi hesaptan ödendi?", "Paid from which account?"), listOf<String?>(null) + accounts.map { it.id }, from,
            { id -> id?.let { i -> accounts.first { it.id == i }.let { a -> "${a.name} · ${a.balance.fmt()}" } } ?: tr("Belirtme", "Don't say") }) { from = it }
        Hint(tr("Sonraki ekstre yüklendiğinde bankanın kaydettiği ödeme esas alınır; bu kayıt yalnızca arada geçen günler içindir.", "When the next statement is imported, the bank's recorded payment is used; this entry only covers the days in between."))
        if (!status.paid.isZero) TextButton({ state.clearCardPayments(st); onClose() }) { Text(tr("Bu ekstre için kaydedilen ödemeleri sil", "Delete payments recorded for this statement"), color = Semantic.danger) }
    }
}

/** CSV / Excel dökümünü içe almadan önce önizleme: sütunlar doğru tanındı mı? */
@Composable
fun CsvImportDialog(state: AppState, fileName: String, text: String, note: String? = null, onClose: () -> Unit) {
    var name by remember { mutableStateOf(fileName.substringBeforeLast('.').take(30)) }
    var last4 by remember { mutableStateOf("") }
    // Dosya bir kez okunur; kart adı ve son 4 hane yalnızca içe alırken etiket olarak eklenir (her tuşta yeniden ayrıştırma yok)
    var flip by remember { mutableStateOf<Boolean?>(null) }
    val preview = remember(text, flip) { runCatching { CsvImport.preview(text, "CSV", "", flip) } }
    FormDialog(
        tr("İşlemleri içe aktar", "Import transactions"), onClose,
        onConfirm = {
            preview.getOrNull()?.let { _ ->
                runCatching { state.store.restore(CsvImport.preview(text, name.ifBlank { "CSV" }, last4, flip).normalized) }
                    .onSuccess { st ->
                        if (st != null) {
                            state.add(st)
                            state.setCardLabel(st, name)
                            state.notify(tr("${st.transactions.size} işlem içe aktarıldı", "${st.transactions.size} transactions imported"))
                            state.cardFilters = setOf("${st.bank}-${st.cardLast4}"); state.periodFilters = emptySet()
                            state.screen = Screen.TRANSACTIONS
                        }
                    }
                    .onFailure { state.notify(tr("İçe aktarılamadı: ${it.message}", "Could not import: ${it.message}")) }
            }
            onClose()
        },
        confirmEnabled = preview.isSuccess, confirmText = tr("İçe aktar", "Import"), icon = Ico.Table,
    ) {
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = Semantic.warning)
        else Hint(tr("Bankanızın internet şubesinden indirdiğiniz işlem dökümü. Tarih, açıklama ve tutar sütunları otomatik tanınır.", "A transaction export downloaded from your bank's online banking. Date, description and amount columns are detected automatically."))
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            FormField(tr("Kart / hesap adı", "Card / account name"), name, { name = it }, Modifier.cell(2f))
            FormField(tr("Son 4 hane (isteğe bağlı)", "Last 4 digits (optional)"), last4, { last4 = it.filter(Char::isLetterOrDigit).take(4) }, Modifier.cell(1f))
        }
        preview.onFailure { Text(it.message ?: tr("Okunamadı", "Could not read"), color = Semantic.danger) }
        preview.onSuccess { p ->
            val st = p.statement
            Text(
                tr("${st.transactions.size} işlem · ${st.transactions.minOf { it.date }.short()} – ${st.transactions.maxOf { it.date }.short()}", "${st.transactions.size} transactions · ${st.transactions.minOf { it.date }.short()} – ${st.transactions.maxOf { it.date }.short()}") +
                    if (p.skipped > 0) tr(" · ${p.skipped} satır atlandı", " · ${p.skipped} rows skipped") else "",
                fontWeight = FontWeight.Medium,
            )
            st.transactions.take(6).forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.date.short(), Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall)
                    Text(t.description, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    Text(displayAmount(t.amount), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        color = if (t.amount.isNegative) Semantic.positive else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (st.transactions.size > 6) Hint(tr("… ve ${st.transactions.size - 6} işlem daha", "… and ${st.transactions.size - 6} more transactions"))
            // Gelir girişleri harcamalardan çoksa sezgi yanılabilir: yön elle çevrilebilir
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Harcamalar dökümde eksi yazılmış", "Spending is negative in the file"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(p.flipped, { flip = it })
            }
            val spend = st.transactions.filter { it.type == TxType.PURCHASE }.fold(Money.ZERO) { a, t -> a + t.amount }
            Hint(tr("Harcama toplamı ${spend.fmt()}. Diğer kartlar ve hesaplar toplam kart borcuna katılmaz; harcama, bütçe ve istatistiklerde görünür.", "Total spending ${spend.fmt()}. Other cards and accounts are not added to total card debt; they show in spending, budget and statistics."))
        }
    }
}

/** Bu uygulamadan dışa aktarılmış abonelik listesini geri alır; aynı ad, tutar, para birimi ve döngüdeki kayıtlar atlanır. */
@Composable
fun SubscriptionImportDialog(state: AppState, text: String, onClose: () -> Unit) {
    val parsed = remember(text) { erp.core.io.CsvSubscriptionImport.parse(text) { erp.core.budget.newId() } }
    val (subs, skipped) = parsed
    fun key(s: erp.core.budget.Subscription) = listOf(s.name.trim().lowercase(), s.amount.minor, s.currency, s.cycle)
    val existing = state.data.subscriptions.map(::key).toSet()
    val fresh = subs.filter { key(it) !in existing }
    val dupes = subs.size - fresh.size
    FormDialog(
        erp.core.text.tr("Abonelikleri içe aktar", "Import subscriptions"), onClose,
        onConfirm = {
            state.update(erp.core.text.tr("${fresh.size} abonelik eklendi", "${fresh.size} subscriptions added")) { it.copy(subscriptions = it.subscriptions + fresh) }
            state.screen = Screen.SUBSCRIPTIONS
            onClose()
        },
        confirmEnabled = fresh.isNotEmpty(), confirmText = erp.core.text.tr("İçe aktar", "Import"), icon = Ico.Repeat,
    ) {
        Text(
            erp.core.text.tr("${fresh.size} yeni abonelik", "${fresh.size} new subscriptions") +
                (if (dupes > 0) erp.core.text.tr(" · $dupes zaten kayıtlı", " · $dupes already saved") else "") +
                (if (skipped > 0) erp.core.text.tr(" · $skipped satır okunamadı", " · $skipped rows unreadable") else ""),
            fontWeight = FontWeight.Medium,
        )
        fresh.take(8).forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                Text("${s.amount.fmtIn(s.currency)} · ${s.cycle.label}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
        }
        if (fresh.size > 8) Hint(erp.core.text.tr("… ve ${fresh.size - 8} abonelik daha", "… and ${fresh.size - 8} more"))
        if (fresh.isEmpty()) Hint(erp.core.text.tr("Eklenecek yeni abonelik yok.", "No new subscriptions to add."))
    }
}
