package erp.app.screens

import androidx.compose.animation.core.Animatable
import erp.core.text.tr
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.datetime.plus
import erp.app.AppState
import erp.app.Screen
import erp.core.budget.cardKey
import erp.app.id
import erp.app.ui.*
import erp.core.model.CardStatement
import erp.core.model.storageKey
import erp.core.budget.CardCycle
import erp.core.budget.CardSchedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button

private fun periodKeyOf(st: CardStatement) = "${st.statementDate.year}-${(st.statementDate.month.ordinal + 1).toString().padStart(2, '0')}"

/** "2026-12-03T11:08:42" → "3 Ara 11:08" */
private fun importedLabel(s: String): String = runCatching {
    val date = kotlinx.datetime.LocalDate.parse(s.substring(0, 10))
    "${date.short()} ${s.substring(11, 16)}"
}.getOrDefault(s)

@Composable
fun StatementsScreen(state: AppState) {
    val info = remember(state.language, state.statementRevision) { state.store.info() }
    val byCard = state.statements.toList().groupBy { it.cardKey() }.entries.sortedBy { (_, l) -> l.first().bank.ordinal }

    val compact = LocalCompact.current
    ScreenScaffold(erp.app.Screen.STATEMENTS.title, tr("${state.statements.size} ekstre · ${byCard.size} kart", "${state.statements.size} statements · ${byCard.size} cards"), actions = {
        if (state.pdfImport && state.fileImport) ActionChip(Ico.Upload, if (compact) tr("Ekstre yükle", "Import statement") else tr("Ekstre yükle  ⌘O", "Import statement  ⌘O"), state.importStatements, filled = true)
        else {
            if (state.backup != null) ActionChip(Ico.Shield, tr("Yedekten yükle", "Restore backup"), { state.dialog = erp.app.Dialog.Backup(restorePath = "") }, filled = true)
            if (state.fileImport) ActionChip(Ico.Table, tr("CSV içe aktar", "Import CSV"), state.importCsv, filled = state.backup == null)
        }
    }) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ico.Sparkle, MaterialTheme.colorScheme.primary, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.pdfImport) tr("Her ay yeni ekstreyi yükleyin; geçmiş aylar burada birikir.", "Import the new statement each month; past months build up here.")
                    else tr("Ekstrelerinizi Mac'ten yedekle getirin ya da CSV olarak ekleyin.", "Bring your statements from the Mac with a backup, or add them as CSV."),
                    fontWeight = FontWeight.Medium,
                )
                Hint(
                    if (state.pdfImport) tr("PDF'leri pencereye sürükleyip bırakabilir ya da birden çok dosyayı aynı anda seçebilirsiniz. Aynı dönemi tekrar yüklerseniz yenisi eskisinin yerine geçer.", "You can drag PDFs onto the window or select several files at once. Importing the same period again replaces the old one.")
                    else tr("Mac uygulamasından aldığınız .erpyedek dosyasını açtığınızda tüm kartlarınız ve geçmiş dönemler buraya gelir.", "Open the .erpyedek file from the Mac app and all your cards and past periods appear here."),
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        if (byCard.isEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    StatementIllustration(Modifier.size(180.dp))
                    Text(tr("Henüz ekstre yok", "No statements yet"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Hint(
                        if (!state.fileImport) tr("Bu cihazda dosya içe aktarma henüz yok.", "File import isn't available on this device yet.")
                        else if (state.pdfImport) tr("Garanti BBVA, İş Bankası ve Enpara kredi kartı ekstreleri okunabiliyor.", "Garanti BBVA, İş Bankası and Enpara credit card statements can be read.")
                        else tr("Bilgisayardaki .erpyedek yedeğini ya da banka CSV dökümünü içe aktarın.", "Import the computer's .erpyedek backup or a bank CSV export."),
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.pdfImport && state.fileImport) ActionChip(Ico.Upload, tr("Ekstre yükle", "Import statement"), state.importStatements, filled = true)
                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.backup != null) ActionChip(Ico.Shield, tr("Yedekten geri yükle", "Restore from backup"), { state.dialog = erp.app.Dialog.Backup(restorePath = "") }, filled = true)
                        if (state.fileImport) ActionChip(Ico.Table, tr("CSV içe aktar", "Import CSV"), state.importCsv, filled = state.backup == null)
                    }
                }
            }
        }

        byCard.forEach { (key, list) ->
            key(key) { CardPanel(state, list.sortedByDescending { it.statementDate }, info) }
            Spacer(Modifier.height(16.dp))
        }

        if (byCard.isNotEmpty()) Hint(
            if (compact) tr("Veriler yalnızca bu cihazda, şifreli olarak saklanır; hiçbir sunucuya gönderilmez.", "Data is stored only on this device, encrypted, and is never sent to a server.")
            else tr("Veriler yalnızca bu bilgisayarda, şifreli olarak saklanır. Uygulamayı arkadaşlarınızla paylaştığınızda herkes kendi bilgisayarında kendi ekstrelerini yükler; kimse diğerinin verisini görmez.", "Data is stored only on this computer, encrypted. When you share the app with friends, everyone imports their own statements on their own computer; nobody sees anyone else's data."),
            Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun CardPanel(state: AppState, list: List<CardStatement>, info: Map<String, erp.app.StatementStore.Info>) {
    val first = list.first()
    val compact = LocalCompact.current
    val key = first.cardKey()
    val active = state.isCardActive(key)
    val manual = state.cardStates[key]
    // CSV / güncel hareket kartlarının kesim günü, asgarisi ve aktif/pasif durumu yoktur: o kontroller gösterilmez
    val isStatementCard = first.bank != erp.core.model.Bank.OTHER
    val controls: @Composable RowScope.() -> Unit = {
        if (isStatementCard) CardStateToggle(active, manual, onChange = { state.setCardActive(key, it) })
        Spacer(Modifier.width(6.dp))
        ActionChip(Ico.Transactions, tr("Tüm işlemleri", "All transactions"), {
            state.cardFilters = setOf(first.cardKey()); state.periodFilters = emptySet(); state.screen = Screen.TRANSACTIONS
        })
        Spacer(Modifier.width(6.dp))
        IconAction(Ico.Trash, tr("Kartın tüm ekstrelerini sil", "Delete all of the card's statements"), { state.dialog = erp.app.Dialog.Confirm(
                tr("Kart silinsin mi?", "Delete card?"),
                tr("${state.cardNameOf(first.cardKey())} kartının tüm ekstreleri, notları ve ödeme kayıtları silinecek. Hemen ardından \"Geri al\" ile geri getirebilirsiniz.",
                    "All statements, notes and payment records of ${state.cardNameOf(first.cardKey())} will be deleted. You can bring them back right after with \"Undo\"."),
                tr("Kartı sil", "Delete card"),
            ) { state.deleteCard(first.cardKey()) } }, Semantic.danger)
    }
    Panel(padding = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(if (compact) 14.dp else 20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
            // Kartın küçük önizlemesi
            Box(
                Modifier.size(58.dp, 38.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(first.bank.gradient, Offset.Zero, Offset(120f, 80f))),
                contentAlignment = Alignment.BottomStart,
            ) { Text(first.cardLast4, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(5.dp)) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    InlineText(state.cardName(first), { state.setCardLabel(first, it) },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), width = 320.dp)
                    if (!active && isStatementCard) {
                        Spacer(Modifier.width(6.dp))
                        Pill(if (manual == null) tr("Pasif · uzun süredir ekstre yok", "Inactive · no statement for a long time") else tr("Pasif", "Inactive"), Semantic.warning, Ico.Pause)
                    }
                }
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    Hint(tr("  ${first.bank.displayName} •${first.cardLast4} · ${list.size} ekstre  ", "  ${first.bank.displayName} •${first.cardLast4} · ${list.size} statements  "))
                    val cyc = state.effectiveCycle(first)
                    val manualCycle = state.cardCycle(key) != null
                    if (isStatementCard) CardCycleEditor(state, first) { open ->
                        DateChip(tr("Kesim ayın ${erp.core.text.TrText.possessive(cyc.cutDay)} · son ödeme ${erp.core.text.TrText.possessive(cyc.dueDay)}", "Cut-off on the ${erp.core.text.ordinal(cyc.cutDay)} · due on the ${erp.core.text.ordinal(cyc.dueDay)}") + if (manualCycle) tr(" · elle", " · manual") else "",
                            if (manualCycle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, Ico.Scissors, open)
                    }
                }
            }
            if (!compact) controls()
        }
        if (compact) FlowRow(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (isStatementCard) CardStateToggle(active, manual, onChange = { state.setCardActive(key, it) })
            ActionChip(Ico.Transactions, tr("Tüm işlemleri", "All transactions"), {
                state.cardFilters = setOf(first.cardKey()); state.periodFilters = emptySet(); state.screen = Screen.TRANSACTIONS
            })
            IconAction(Ico.Trash, tr("Kartın tüm ekstrelerini sil", "Delete all of the card's statements"), { state.dialog = erp.app.Dialog.Confirm(
                tr("Kart silinsin mi?", "Delete card?"),
                tr("${state.cardNameOf(first.cardKey())} kartının tüm ekstreleri, notları ve ödeme kayıtları silinecek. Hemen ardından \"Geri al\" ile geri getirebilirsiniz.",
                    "All statements, notes and payment records of ${state.cardNameOf(first.cardKey())} will be deleted. You can bring them back right after with \"Undo\"."),
                tr("Kartı sil", "Delete card"),
            ) { state.deleteCard(first.cardKey()) } }, Semantic.danger)
        }
        // Çok yıllık geçmişte çubuklar ezilmesin: son 12 ekstre
        if (list.size > 1) DebtTrend(list.take(12).reversed(), first.bank.gradient[1])
        list.forEach { st ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            key(st.id()) { StatementRow(state, st, info[st.id()]) }
        }
    }
}

/**
 * Aktif / Pasif / Otomatik. Otomatikte kart, son ekstresi en yeni ekstreden çok eskiyse pasif sayılır.
 * Pasif kartlar Genel bakıştaki toplam borç ve yaklaşan ödemelerden çıkar.
 */
@Composable
private fun CardStateToggle(active: Boolean, manual: String?, onChange: (Boolean?) -> Unit) {
    val options = listOf(true to tr("Aktif", "Active"), false to tr("Pasif", "Inactive"), null to tr("Otomatik", "Automatic"))
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            val selected = when (value) {
                null -> manual == null
                else -> manual != null && active == value
            }
            val color = when (value) { true -> Semantic.positive; false -> Semantic.warning; null -> MaterialTheme.colorScheme.primary }
            Text(
                label + if (value == null && manual == null) (if (active) tr(" · aktif", " · active") else tr(" · pasif", " · inactive")) else "",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) color else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { if (!selected) onChange(value) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/** Dönem dönem ekstre borcu: soldan sağa eskiden yeniye. */
@Composable
private fun DebtTrend(list: List<CardStatement>, color: Color) {
    val max = list.maxOf { it.totalDebt.minor }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 20.dp).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        list.forEach { st -> key(st.storageKey()) {
            val anim = remember { Animatable(0f) }
            LaunchedEffect(st.totalDebt) { anim.animateTo((st.totalDebt.minor.toFloat() / max).coerceIn(0.04f, 1f), tween(700)) }
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Text(st.totalDebt.fmt(false), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.fillMaxWidth().weight(1f, fill = false).fillMaxHeight(anim.value).clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.8f)))
                Text(st.statementDate.short(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        }
    }
}

@Composable
private fun StatementRow(state: AppState, st: CardStatement, info: erp.app.StatementStore.Info?) {
    HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { hovered ->
        IconTile(Ico.Receipt, st.bank.gradient[1], 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(if (LocalCompact.current) st.statementDate.monthLabel() else tr("${st.statementDate.monthLabel()} ekstresi", "${st.statementDate.monthLabel()} statement"), fontWeight = FontWeight.Medium)
                if (st.reconciles) Pill(tr("Toplamlar tutuyor", "Totals match"), Semantic.positive, Ico.Check)
                else Pill(tr("Satırlar toplamı tutmuyor", "Lines don't add up"), Semantic.warning, Ico.Alert)
                if (info?.outdated == true) Pill(tr("Eski okuyucu", "Old parser"), Semantic.warning, Ico.Refresh)
            }
            Hint(
                tr("Kesim ${st.statementDate.short()} · son ödeme ${st.dueDate.short()} · ${st.transactions.size} işlem", "Cut-off ${st.statementDate.short()} · due ${st.dueDate.short()} · ${st.transactions.size} transactions") +
                    (info?.let { tr(" · yüklendi ${importedLabel(it.importedAt)}", " · imported ${importedLabel(it.importedAt)}") } ?: ""),
            )
        }
        RowActions(hovered) {
            IconAction(Ico.Transactions, tr("Bu ekstrenin işlemleri", "This statement's transactions"), {
                state.cardFilters = setOf(st.cardKey()); state.periodFilters = setOf(periodKeyOf(st)); state.screen = Screen.TRANSACTIONS
            })
            IconAction(Ico.Refresh, tr("Yeniden oku", "Re-read"), { state.reparseStatement(st) })
            IconAction(Ico.Trash, tr("Ekstreyi sil", "Delete statement"), { state.deleteStatement(st) }, Semantic.danger)
            Spacer(Modifier.width(8.dp))
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 6.dp)) {
            Text(st.totalDebt.fmt(), fontWeight = FontWeight.SemiBold)
            if (st.bank != erp.core.model.Bank.OTHER) Hint(tr("asgari ${st.minimumPayment.fmt()}", "minimum ${st.minimumPayment.fmt()}"))
        }
    }
}

/**
 * Kartın hesap kesim ve son ödeme gününü düzenleyen açılır pencere. [st] kartın son ekstresi olmalı.
 * Kaydedilen günler sonraki dönemlerin takvimini, hatırlatmaları ve kart yüzündeki son ödeme tarihini belirler;
 * yüklenmiş ekstrelerin kendi tarihleri değişmez.
 */
@Composable
fun CardCycleEditor(state: AppState, st: CardStatement, anchor: @Composable (open: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val latest = state.latestAll.firstOrNull { it.cardKey() == st.cardKey() } ?: st
    Box {
        anchor { open = true }
        DropdownMenu(open, { open = false }) {
            val current = state.effectiveCycle(latest)
            var cut by remember(open) { mutableStateOf(current.cutDay) }
            var due by remember(open) { mutableStateOf(current.dueDay) }
            Column(Modifier.width(adaptive(340.dp, 300.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(tr("${state.cardName(latest)} · tarihler", "${state.cardName(latest)} · dates"), fontWeight = FontWeight.SemiBold)
                Hint(tr("Bankanızdan kesim tarihini değiştirdiyseniz buraya girin. Takvim, hatırlatmalar ve kart yüzü sonraki dönemleri buna göre gösterir; yüklenmiş ekstreler değişmez.", "If you changed the cut-off date with your bank, enter it here. The calendar, reminders and card face use it for later periods; imported statements do not change."))
                Spacer(Modifier.height(10.dp))
                DayStepper(tr("Hesap kesim günü", "Cut-off day"), cut) { cut = it }
                DayStepper(tr("Son ödeme günü", "Due day"), due) { due = it }
                val cycle = CardCycle(cut, due)
                val preview = CardSchedule.upcoming(latest, cycle, state.today.plus(kotlinx.datetime.DatePeriod(months = 2)))
                    .filter { it.due >= state.today }.take(2)
                Spacer(Modifier.height(6.dp))
                preview.forEach { p ->
                    val shifted = p.due.day != CardSchedule.nextDay(p.cut, due).day
                    Hint(tr("Kesim ${p.cut.short()} → son ödeme ${p.due.short()}", "Cut-off ${p.cut.short()} → due ${p.due.short()}") + if (shifted) tr(" (hafta sonundan kaydı)", " (moved from a weekend)") else "")
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.cardCycle(latest.cardKey()) != null) TextButton({ state.setCardCycle(latest, null); open = false }) { Text(tr("Ekstreye göre", "From statement")) }
                    Spacer(Modifier.weight(1f))
                    TextButton({ open = false }) { Text(tr("Vazgeç", "Cancel")) }
                    Button({
                        state.setCardCycle(latest, if (cycle == state.derivedCycle(latest) && latest.nextStatementDate == null) null else cycle)
                        open = false
                    }) { Text(tr("Kaydet", "Save")) }
                }
            }
        }
    }
}

/** 1–31 arası gün seçici: eksi / artı ve sık kullanılan günler. */
@Composable
private fun DayStepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconAction(Ico.ChevronLeft, tr("Bir gün önce", "One day earlier"), { onChange(if (value <= 1) 31 else value - 1) }, size = 28.dp)
        Text(tr("ayın ${erp.core.text.TrText.possessive(value)}", "the ${erp.core.text.ordinal(value)}"), Modifier.width(76.dp), fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconAction(Ico.Chevron, tr("Bir gün sonra", "One day later"), { onChange(if (value >= 31) 1 else value + 1) }, size = 28.dp)
    }
}
