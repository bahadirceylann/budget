package erp.app.screens

import kotlinx.coroutines.launch
import kotlin.math.roundToLong
import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import erp.app.AppState
import erp.app.Dialog
import erp.app.ui.*
import erp.core.analysis.daysBetween
import erp.core.budget.*
import erp.core.model.Money
import erp.core.model.sum
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private fun LocalDate.monthStart() = LocalDate(year, month, 1)
private fun LocalDate.periodInput() = "${(month.ordinal + 1).toString().padStart(2, '0')}.$year"
private fun parsePeriod(s: String): LocalDate? = runCatching {
    val (m, y) = s.trim().split('.', '/').map { it.trim().toInt() }; LocalDate(if (y < 100) 2000 + y else y, m, 1)
}.getOrNull()

fun newBillTemplate(state: AppState) = Bill(newId(), "", BillType.ELECTRICITY, Money.ZERO, state.today.monthStart(), state.today)

@Composable
fun BillsScreen(state: AppState) {
    val data = state.data
    val bills = data.bills
    val latestPeriod = bills.maxOfOrNull { it.period.monthStart() } ?: state.today.monthStart()
    val thisMonth = bills.filter { it.period.monthStart() == latestPeriod }
    val unpaid = bills.filter { !it.isPaid }
    val balances = Ledger.balances(bills, data.settlements)

    ScreenScaffold(erp.app.Screen.BILLS.title, actions = {
        ActionChip(Ico.Person, tr("Kişi ekle", "Add person"), { state.dialog = Dialog.AddPerson })
        ActionChip(Ico.Plus, tr("Yeni fatura", "New bill"), { state.dialog = Dialog.BillForm(newBillTemplate(state), true) }, filled = true)
    }) {
        ResponsiveRow(compactColumns = 2) {
            Kpi(tr("${latestPeriod.monthLabel()} faturaları", "${latestPeriod.monthLabel()} bills"), thisMonth.map { it.amount }.sum(), Modifier.cell(), icon = Ico.Receipt,
                accent = Color(0xFFF76B15), hint = tr("${thisMonth.size} fatura", "${thisMonth.size} bills"))
            Kpi(tr("Benim payım", "My share"), thisMonth.map { it.myShare() }.sum(), Modifier.cell(), icon = Ico.Person)
            val late = unpaid.any { it.dueDate < state.today }
            Kpi(tr("Ödenmemiş", "Unpaid"), unpaid.map { it.amount }.sum(), Modifier.cell(), icon = if (late) Ico.Alert else Ico.Clock,
                accent = if (late) Semantic.danger else Semantic.warning,
                valueColor = if (late) Semantic.danger else Color.Unspecified,
                hint = tr("${unpaid.size} fatura", "${unpaid.size} bills") + if (late) tr(" · gecikmiş var", " · some overdue") else "")
            val owedToMe = balances.values.filter { !it.isNegative }.sum()
            val iOwe = balances.values.filter { it.isNegative }.sum().abs()
            Kpi(tr("Hesaplaşma", "Settle up"), null, Modifier.cell(), icon = Ico.Exchange, accent = Semantic.positive,
                text = if (owedToMe >= iOwe) "+" + (owedToMe - iOwe).fmt() else "-" + (iOwe - owedToMe).fmt(),
                valueColor = if (owedToMe >= iOwe) Semantic.positive else Semantic.danger,
                hint = tr("Alacak ${owedToMe.fmt()} · borç ${iOwe.fmt()}", "Owed to me ${owedToMe.fmt()} · I owe ${iOwe.fmt()}"))
        }
        Spacer(Modifier.height(16.dp))

        var quick by remember { mutableStateOf("") }
        QuickField(quick, { quick = it }, if (LocalCompact.current) tr("Hızlı ekle: Elektrik 850", "Quick add: Electricity 850") else tr("Hızlı ekle: fatura adı ve tutar yazıp Enter'a basın — ör. Elektrik 850 ya da ASKİ su 320,50", "Quick add: type a bill name and amount, then press Enter — e.g. Electricity 850 or Water 320.50"), leading = Ico.Plus,
            modifier = Modifier.fillMaxWidth(), onSubmit = {
                val e = QuickEntry.parse(quick)
                if (e == null || e.currency != Currency.TRY) state.notify(tr("Ad ve TL tutar yazın, ör. \"Doğalgaz 1.250\"", "Type a name and TL amount, e.g. \"Gas 1,250\""))
                else {
                    val b = newBillTemplate(state).copy(title = e.name, type = guessBillType(e.name) ?: BillType.OTHER, amount = e.amount)
                    state.saveBill(b, tr("${e.name} faturası eklendi (bu ay, ödenmedi)", "${e.name} bill added (this month, unpaid)"))
                    quick = ""
                }
            })
        Spacer(Modifier.height(16.dp))

        val compact = LocalCompact.current
        // Tüm ekstreleri tarar: hızlı ekleme kutusundaki her harfte değil, yalnızca veri değişince
        val suggestions = remember(state.language, state.statementRevision, data) { Detector.bills(state.statements, data) }
        if (suggestions.isNotEmpty()) {
            fun toBill(s: BillSuggestion) = Bill(
                // Ödeme tarihinden bir önceki ay, faturanın dönemi kabul edilir
                id = newId(), title = s.title, type = s.type, amount = s.amount,
                period = s.date.minus(DatePeriod(months = 1)).monthStart(), dueDate = s.date,
                paidDate = s.date, paidBy = ME, note = s.paymentMethod,
            )
            Panel {
                SectionTitle(tr("Kart ekstrelerinde ödenmiş faturalar (${suggestions.size})", "Bills paid on card statements (${suggestions.size})"), icon = Ico.Sparkle) {
                    ActionChip(Ico.Check, tr("Tümünü ekle", "Add all"), {
                        val list = suggestions.map(::toBill)
                        state.update(tr("${list.size} fatura eklendi", "${list.size} bills added")) { it.copy(bills = it.bills + list) }
                    })
                }
                suggestions.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (compact) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconTile(s.type.icon, s.type.color, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.Medium, maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Hint("${s.type.label} · ${s.paymentMethod} · ${s.date.short()}")
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(s.amount.fmt(), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 46.dp, top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                IconAction(Ico.Close, tr("Yoksay", "Ignore"), { state.update(tr("Öneri gizlendi", "Suggestion hidden")) { it.copy(dismissedSuggestions = it.dismissedSuggestions + s.key) } })
                                IconAction(Ico.Edit, tr("Düzenleyerek ekle", "Edit and add"), { state.dialog = Dialog.BillForm(toBill(s), true) })
                                Spacer(Modifier.width(6.dp))
                                ActionChip(Ico.Plus, tr("Ekle", "Add"), { state.saveBill(toBill(s), "${s.title} eklendi") })
                            }
                        }
                    } else {
                        HoverRow { hovered ->
                            IconTile(s.type.icon, s.type.color, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                Text(s.title, fontWeight = FontWeight.Medium)
                                Hint("${s.type.label} · ${s.paymentMethod} · ${s.date.long()}")
                            }
                            Text(s.amount.fmt(), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp))
                            IconAction(Ico.Close, tr("Yoksay", "Ignore"), { state.update(tr("Öneri gizlendi", "Suggestion hidden")) { it.copy(dismissedSuggestions = it.dismissedSuggestions + s.key) } },
                                if (hovered) Semantic.danger else MaterialTheme.colorScheme.onSurfaceVariant)
                            IconAction(Ico.Edit, tr("Düzenleyerek ekle", "Edit and add"), { state.dialog = Dialog.BillForm(toBill(s), true) })
                            Spacer(Modifier.width(4.dp))
                            ActionChip(Ico.Plus, tr("Ekle", "Add"), { state.saveBill(toBill(s), "${s.title} eklendi") })
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        ResponsiveRow {
            Panel(Modifier.cell(2f), padding = 0.dp) {
                Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Faturalarım", "My bills"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Hint(if (LocalCompact.current) "" else tr("Başlığa ya da tutara tıklayıp yerinde değiştirin", "Tap the title or amount to edit in place"))
                }
                if (bills.isEmpty()) Hint(tr("Henüz fatura yok. Yukarıdaki kutuya \"Elektrik 850\" yazmanız yeterli.", "No bills yet. Just type \"Electricity 850\" in the box above."), Modifier.padding(20.dp))
                bills.groupBy { it.period.monthStart() }.entries.sortedByDescending { it.key }.forEach { (period, list) ->
                    Row(Modifier.fillMaxWidth().padding(20.dp, 10.dp)) {
                        Text(period.monthLabel(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text(tr("toplam ${list.map { it.amount }.sum().fmt()} · payım ${list.map { it.myShare() }.sum().fmt()}", "total ${list.map { it.amount }.sum().fmt()} · my share ${list.map { it.myShare() }.sum().fmt()}"),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    list.sortedBy { it.dueDate }.forEach { b ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        key(b.id) { BillRow(state, b) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }
            Column(Modifier.cell(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                PeoplePanel(state, balances)
                Panel {
                    SectionTitle(tr("Türe göre son 6 ay", "Last 6 months by type"))
                    val months = (5 downTo 0).map { latestPeriod.minus(DatePeriod(months = it)) }
                    BillType.entries.forEach { type ->
                        val series = months.map { m -> bills.filter { it.type == type && it.period.monthStart() == m }.map { it.amount }.sum() }
                        if (series.all { it.isZero }) return@forEach
                        val max = series.maxOf { it.minor }.coerceAtLeast(1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTile(type.icon, type.color, 24.dp); Spacer(Modifier.width(8.dp))
                            Text(type.label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Hint(tr("son: ${series.last().fmt()}", "latest: ${series.last().fmt()}"))
                        }
                        Row(Modifier.fillMaxWidth().height(52.dp).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
                            series.forEach { v -> GrowBar(v.minor.toFloat() / max, type.color.copy(alpha = if (v.isZero) 0.15f else 0.85f), Modifier.weight(1f)) }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text(months.first().monthLabel(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            Text(months.last().monthLabel(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (bills.isEmpty()) Hint("—")
                }
            }
        }
    }
}

/** Aşağıdan yukarı büyüyerek açılan sütun. */
@Composable
private fun RowScope.GrowBar(fraction: Float, color: Color, modifier: Modifier) {
    val anim = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(fraction) { anim.animateTo(fraction.coerceIn(0.04f, 1f), androidx.compose.animation.core.tween(700)) }
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(anim.value).clip(RoundedCornerShape(5.dp)).background(color))
    }
}

@Composable
private fun PeoplePanel(state: AppState, balances: Map<String, Money>) {
    val data = state.data
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val clipScope = androidx.compose.runtime.rememberCoroutineScope()
    Panel {
        SectionTitle(tr("Kişiler ve hesaplaşma", "People and settling up"), icon = Ico.People)
        var newName by remember { mutableStateOf("") }
        QuickField(newName, { newName = it }, tr("Kişi adı yazıp Enter (ev arkadaşı, aile…)", "Type a name and press Enter (roommate, family…)"), leading = Ico.Person, modifier = Modifier.fillMaxWidth(), onSubmit = {
            if (newName.isNotBlank()) { state.addPerson(newName.trim().replaceFirstChar { it.uppercase() }); newName = "" }
        })
        Spacer(Modifier.height(8.dp))
        data.people.forEach { p -> key(p.id) {
            val bal = balances[p.id] ?: Money.ZERO
            HoverRow(Modifier.padding(vertical = 2.dp)) { hovered ->
                Box(Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text(p.name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    InlineText(p.name, { state.renamePerson(p.id, it) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), width = 160.dp)
                    Text(
                        "  " + when { bal.isZero -> tr("Hesap kapalı", "All settled"); bal.isNegative -> tr("Ona ${bal.abs().fmt()} borçlusunuz", "You owe them ${bal.abs().fmt()}"); else -> tr("Size ${bal.fmt()} borçlu", "They owe you ${bal.fmt()}") },
                        style = MaterialTheme.typography.bodySmall,
                        color = when { bal.isZero -> MaterialTheme.colorScheme.onSurfaceVariant; bal.isNegative -> Semantic.danger; else -> Semantic.positive },
                    )
                }
                if (!bal.isZero) IconAction(Ico.Check, tr("Hesabı kapat (${bal.abs().fmt()})", "Settle (${bal.abs().fmt()})"), { state.settle(p.id, theyPaid = !bal.isNegative, amount = bal.abs()) }, Semantic.positive)
                IconAction(Ico.Exchange, tr("Ödeme kaydet", "Record payment"), { state.dialog = Dialog.Settle(p.id) })
                RowActions(hovered) {
                    IconAction(Ico.Trash, tr("Kişiyi sil", "Delete person"), {
                        if (!state.deletePerson(p.id)) state.notify(tr("${p.name} faturalarda ya da ödemelerde geçiyor; önce oradan çıkarın.", "${p.name} appears in bills or payments; remove them there first."))
                    }, Semantic.danger)
                    IconAction(Ico.Copy, tr("Hesap özetini kopyala (mesajla göndermek için)", "Copy summary (to send as a message)"), {
                    // Paylaşılan metinde tutarlar her zaman açık yazılır (gizleme yalnız ekran içindir).
                    val text = Ledger.summary(p.id, p.name, data.bills, data.settlements, { it.format() }, { it.short() })
                    clipScope.launch {
                        runCatching { clipboard.setClipEntry(erp.app.plainTextClip(text)) }
                            .onSuccess { state.notify(tr("${p.name} için hesap özeti panoya kopyalandı", "Summary for ${p.name} copied to clipboard")) }
                            .onFailure { state.notify(tr("Panoya kopyalanamadı: ${it.message}", "Could not copy to clipboard: ${it.message}")) }
                    }
                }) }
            }
        }
        }
        val recent = data.settlements.sortedByDescending { it.date }.take(5)
        if (recent.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text(tr("Son ödemeler", "Recent payments"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            recent.forEach { s ->
                KeyValue("${s.date.short()} · ${data.personName(s.from)} → ${data.personName(s.to)}", s.amount.fmt())
            }
        }
    }
}

@Composable
private fun BillRow(state: AppState, b: Bill) {
    val days = daysBetween(state.today, b.dueDate)
    HoverRow(Modifier.padding(horizontal = adaptive(14.dp, 10.dp), vertical = 6.dp)) { hovered ->
        IconTile(b.type.icon, b.type.color, adaptive(38.dp, 32.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                InlineText(b.title, { state.saveBill(b.copy(title = it)) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), width = 240.dp)
                Spacer(Modifier.width(6.dp))
                when {
                    b.isPaid -> Pill(if (b.paidBy == ME) tr("Ödendi", "Paid") else tr("${state.data.personName(b.paidBy!!)} ödedi", "${state.data.personName(b.paidBy!!)} paid"), Semantic.positive, Ico.Check)
                    days < 0 -> Pill(tr("${-days} gün gecikti", "${-days} days overdue"), Semantic.danger, Ico.Alert)
                    days <= 5 -> Pill(if (days == 0) tr("Bugün son gün", "Due today") else tr("$days gün kaldı", "$days days left"), Semantic.warning, Ico.Clock)
                }
                Spacer(Modifier.width(6.dp))
                DatePick(b.dueDate, state.today, { state.moveBillDue(b, it) }, tr("Son ödeme tarihi", "Due date")) { open ->
                    DateChip(tr("Son ödeme ${b.dueDate.short()}", "Due ${b.dueDate.short()}"), MaterialTheme.colorScheme.onSurfaceVariant, onClick = open)
                }
            }
            val shareText = if (b.isShared) b.shares().entries.joinToString(", ") { (id, m) -> "${state.data.personName(id)} ${m.fmt()}" } else null
            Hint("  " + listOfNotNull(b.type.label, b.consumption?.let { c -> "${formatNum(c)} ${b.type.unit ?: ""}".trim() + (b.unitPrice?.let { tr(" · ${formatNum(it)} TL/${b.type.unit ?: "birim"}", " · ${formatNum(it)} TL/${b.type.unit ?: "unit"}") } ?: "") }, shareText)
                .joinToString(" · "))
        }
        RowActions(hovered) {
            if (!b.isPaid) { ActionChip(Ico.Check, tr("Ödedim", "I paid"), { state.markBillPaid(b) }, Semantic.positive); Spacer(Modifier.width(4.dp)) }
            IconAction(Ico.CopyNext, tr("Sonraki aya kopyala", "Copy to next month"), {
                state.saveBill(
                    b.copy(id = newId(), period = b.period.plus(DatePeriod(months = 1)), dueDate = b.dueDate.plus(DatePeriod(months = 1)),
                        paidBy = null, paidDate = null, consumption = null),
                    tr("${b.title} ${b.period.plus(DatePeriod(months = 1)).monthLabel()} için eklendi", "${b.title} added for ${b.period.plus(DatePeriod(months = 1)).monthLabel()}"),
                )
            })
            IconAction(Ico.Edit, tr("Tüm ayrıntılar", "All details"), { state.dialog = Dialog.BillForm(b, false) })
            IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteBill(b) }, Semantic.danger)
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.width(adaptive(140.dp, 108.dp)), horizontalAlignment = Alignment.End) {
            InlineMoney(b.amount, b.amount.fmt(), { v -> state.saveBill(b.copy(amount = v)) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
            if (b.isShared) Hint(tr("payım ${b.myShare().fmt()}", "my share ${b.myShare().fmt()}"), Modifier.padding(end = 6.dp))
        }
    }
}

private fun formatNum(d: Double): String {
    val r = kotlin.math.round(d * 100) / 100
    return (if (r == kotlin.math.floor(r)) r.toLong().toString() else r.toString()).replace('.', ',')
}

@Composable
fun BillDialog(state: AppState, initial: Bill, isNew: Boolean, onClose: () -> Unit) {
    val data = state.data
    var title by remember { mutableStateOf(initial.title) }
    var type by remember { mutableStateOf(initial.type) }
    var amount by remember { mutableStateOf(if (initial.amount.isZero) "" else initial.amount.input()) }
    var period by remember { mutableStateOf(initial.period.periodInput()) }
    var due by remember { mutableStateOf(initial.dueDate.input()) }
    var consumption by remember { mutableStateOf(initial.consumption?.let(::formatNum) ?: "") }
    var paidBy by remember { mutableStateOf(initial.paidBy) }
    var paidDate by remember { mutableStateOf((initial.paidDate ?: state.today).input()) }
    var mode by remember { mutableStateOf(initial.splitMode) }
    val everyone = listOf(ME) + data.people.map { it.id }
    var selected by remember { mutableStateOf(initial.participants.map { it.personId }.toSet().ifEmpty { setOf(ME) }) }
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            initial.participants.forEach { p ->
                put(p.personId, when (initial.splitMode) {
                    SplitMode.PERCENT -> formatNum(p.value / 100.0)
                    SplitMode.AMOUNT -> Money(p.value).input()
                    SplitMode.EQUAL -> ""
                })
            }
        }
    }

    val parsedAmount = parseMoneyInput(amount)?.takeIf { !it.isZero }   // 0 TL kayıt anlamsız
    val parsedPeriod = parsePeriod(period)
    val parsedDue = parseDateInput(due)
    val parsedPaidDate = parseDateInput(paidDate)
    val parsedConsumption = consumption.replace(',', '.').toDoubleOrNull()
    val ordered = everyone.filter { it in selected }
    val participants: List<Participant>? = if (ordered.size <= 1 && ME in selected) emptyList() else ordered.map { id ->
        val v = values[id] ?: ""
        Participant(id, when (mode) {
            SplitMode.EQUAL -> 0
            SplitMode.PERCENT -> parsePercentBasisPoints(v) ?: return@map null
            SplitMode.AMOUNT -> parseMoneyInput(v)?.minor ?: return@map null
        })
    }.let { list -> if (list.any { it == null }) null else list.filterNotNull() }
    val percentOk = mode != SplitMode.PERCENT || participants.isNullOrEmpty() || participants.sumOf { it.value } == 10_000L
    val amountOk = mode != SplitMode.AMOUNT || participants.isNullOrEmpty() || parsedAmount == null || participants.sumOf { it.value } == parsedAmount.minor
    val valid = title.isNotBlank() && parsedAmount != null && parsedPeriod != null && parsedDue != null && participants != null &&
        percentOk && amountOk && selected.isNotEmpty() && (paidBy == null || parsedPaidDate != null) &&
        (consumption.isBlank() || parsedConsumption != null)

    FormDialog(
        title = if (isNew) tr("Yeni fatura", "New bill") else tr("Faturayı düzenle", "Edit bill"),
        icon = type.icon,
        onDismiss = onClose, confirmEnabled = valid,
        onConfirm = {
            val bill = initial.copy(
                title = title.trim(), type = type, amount = parsedAmount!!, period = parsedPeriod!!, dueDate = parsedDue!!,
                paidBy = paidBy, paidDate = if (paidBy != null) parsedPaidDate else null,
                splitMode = mode, participants = participants!!, consumption = parsedConsumption,
            )
            state.saveBill(bill, if (isNew) tr("${bill.title} eklendi", "${bill.title} added") else tr("${bill.title} kaydedildi", "${bill.title} saved"))
            onClose()
        },
    ) {
        val compact = LocalCompact.current
        FormField(tr("Başlık", "Title"), title, { title = it }, Modifier.fillMaxWidth())
        ChipSelector(tr("Tür", "Type"), BillType.entries, type, { it.label }, icon = { it.icon }) { type = it }
        if (compact) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField(tr("Tutar", "Amount"), amount, { amount = it }, Modifier.weight(1f), error = amount.isNotEmpty() && parsedAmount == null)
                FormField(tr("Dönem (aa.yyyy)", "Period (mm.yyyy)"), period, { period = it }, Modifier.weight(1f), error = parsedPeriod == null)
            }
            DateField(tr("Son ödeme", "Due date"), due, { due = it }, state.today, Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField(tr("Tutar", "Amount"), amount, { amount = it }, Modifier.weight(1f), error = amount.isNotEmpty() && parsedAmount == null)
                FormField(tr("Dönem (aa.yyyy)", "Period (mm.yyyy)"), period, { period = it }, Modifier.weight(1f), error = parsedPeriod == null)
                DateField(tr("Son ödeme", "Due date"), due, { due = it }, state.today, Modifier.weight(1f))
            }
        }
        if (type.unit != null) FormField(tr("Tüketim (${type.unit}, isteğe bağlı)", "Usage (${type.unit}, optional)"), consumption, { consumption = it }, Modifier.fillMaxWidth(),
            error = consumption.isNotBlank() && parsedConsumption == null, hint = tr("Birim fiyat değişimini izlemek için", "To track unit price changes"))

        ChipSelector(tr("Paylaşanlar", "Shared with"), everyone, everyone.first(), { data.personName(it) }, isSelected = { it in selected }) { id ->
            selected = if (id in selected) selected - id else selected + id
        }
        var newPerson by remember { mutableStateOf("") }
        QuickField(newPerson, { newPerson = it }, tr("Listede yoksa adını yazıp Enter'a basın, hemen eklenir", "If not listed, type the name and press Enter to add"), leading = Ico.Person, modifier = Modifier.fillMaxWidth(), onSubmit = {
            val n = newPerson.trim().replaceFirstChar { it.uppercase() }
            if (n.isNotEmpty()) {
                val p = Person(newId(), n)
                state.update { it.copy(people = it.people + p) }
                selected = selected + p.id
                newPerson = ""
            }
        })
        if (ordered.size > 1) {
            ChipSelector(tr("Bölüşme", "Split"), SplitMode.entries, mode, { it.label }) { mode = it }
            if (mode != SplitMode.EQUAL) ResponsiveRow(spacing = 8.dp, compactColumns = 2, compactSpacing = 8.dp) {
                ordered.forEach { id ->
                    FormField("${data.personName(id)} ${if (mode == SplitMode.PERCENT) "%" else "TL"}", values[id] ?: "", { values[id] = it }, Modifier.cell())
                }
            }
            if (!percentOk) Text(tr("Yüzdelerin toplamı 100 olmalı.", "Percentages must add up to 100."), color = Semantic.danger, style = MaterialTheme.typography.bodySmall)
            if (!amountOk) Text(tr("Tutarların toplamı fatura tutarına eşit olmalı.", "Amounts must add up to the bill amount."), color = Semantic.danger, style = MaterialTheme.typography.bodySmall)
            if (parsedAmount != null && participants != null && percentOk && amountOk) {
                Text(tr("Paylar: ", "Shares: ") + Splitter.split(parsedAmount, mode, participants).entries.joinToString(", ") { (id, m) -> "${data.personName(id)} ${m.fmt()}" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        // Ben paylaşanlar arasında değilsem fatura bütçeme hiç girmez: bunu sessizce yapmak yerine söyle
        if (ME !in selected && selected.isNotEmpty()) Text(
            tr("Bu faturada sizin payınız yok; aylık bütçenize gider olarak yazılmaz.", "You have no share in this bill; it won't count as an expense in your budget."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
        ChipSelector(tr("Kim ödedi?", "Who paid?"), listOf<String?>(null) + ordered, paidBy, { if (it == null) tr("Henüz ödenmedi", "Not paid yet") else data.personName(it) }) { paidBy = it }
        if (paidBy != null) FormField(tr("Ödeme tarihi", "Payment date"), paidDate, { paidDate = it }, if (compact) Modifier.fillMaxWidth() else Modifier.width(200.dp), error = parsedPaidDate == null)
        if (!isNew) ActionChip(Ico.Trash, tr("Faturayı sil", "Delete bill"), { state.deleteBill(initial); onClose() }, Semantic.danger)
    }
}

@Composable
fun PersonDialog(state: AppState, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    FormDialog(tr("Kişi ekle", "Add person"), onClose, confirmEnabled = name.isNotBlank(), icon = Ico.Person, onConfirm = {
        state.addPerson(name.trim())
        onClose()
    }) {
        FormField(tr("Ad", "Name"), name, { name = it }, Modifier.fillMaxWidth())
    }
}

@Composable
fun SettlementDialog(state: AppState, initialPerson: String?, onClose: () -> Unit) {
    val balances = Ledger.balances(state.data.bills, state.data.settlements)
    var personId by remember { mutableStateOf(initialPerson ?: state.data.people.firstOrNull()?.id) }
    val balance = personId?.let { balances[it] } ?: Money.ZERO
    // Varsayılan yön ve tutar bakiyeyi kapatacak şekilde gelir
    var theyPaid by remember(personId) { mutableStateOf(!balance.isNegative) }
    var amount by remember(personId) { mutableStateOf(if (balance.isZero) "" else balance.abs().input()) }
    var date by remember { mutableStateOf(state.today.input()) }
    val parsed = parseMoneyInput(amount)
    val parsedDate = parseDateInput(date)
    val name = personId?.let { state.data.personName(it) } ?: ""
    FormDialog(tr("Hesaplaşma", "Settle up"), onClose, icon = Ico.Exchange,
        confirmEnabled = personId != null && parsed != null && !parsed.isZero && parsedDate != null, onConfirm = {
            state.settle(personId!!, theyPaid, parsed!!, parsedDate!!)
            onClose()
        }) {
        if (state.data.people.isEmpty()) {
            Hint(tr("Henüz kişi yok. Adını yazıp Enter'a basın:", "No people yet. Type a name and press Enter:"))
            var n by remember { mutableStateOf("") }
            QuickField(n, { n = it }, tr("Kişi adı", "Name"), leading = Ico.Person, modifier = Modifier.fillMaxWidth(), onSubmit = {
                if (n.isNotBlank()) {
                    val p = Person(newId(), n.trim().replaceFirstChar { it.uppercase() })
                    state.update { it.copy(people = it.people + p) }
                    personId = p.id
                }
            })
            return@FormDialog
        }
        ChipSelector(tr("Kiminle?", "With whom?"), state.data.people.map { it.id }, personId, { state.data.personName(it!!) }) { personId = it }
        if (!balance.isZero) Hint(if (balance.isNegative) tr("Şu an ona ${balance.abs().fmt()} borçlusunuz.", "You currently owe them ${balance.abs().fmt()}.") else tr("Şu an size ${balance.fmt()} borçlu.", "They currently owe you ${balance.fmt()}."))
        ChipSelector(tr("Yön", "Direction"), listOf(true, false), theyPaid, { if (it) tr("$name bana ödedi", "$name paid me") else tr("Ben ${erp.core.text.TrText.dative(name)} ödedim", "I paid $name") }) { theyPaid = it }
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            FormField(tr("Tutar", "Amount"), amount, { amount = it }, Modifier.cell(), error = amount.isNotEmpty() && parsed == null)
            DateField(tr("Tarih", "Date"), date, { date = it }, state.today, Modifier.cell())
        }
    }
}

/**
 * "19,99" → 1999 baz puan. Kesmek yerine yuvarlar: 19.99 * 100 ikili kayan noktada 1998.999… olur ve
 * kesilince yüzdelerin toplamı 100'ü tutmazdı. Negatif ya da sayı olmayan girdi null.
 */
internal fun parsePercentBasisPoints(v: String): Long? =
    v.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.let { (it * 100).roundToLong() }
