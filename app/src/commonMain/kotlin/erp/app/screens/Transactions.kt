package erp.app.screens

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.core.budget.cardKey
import erp.core.model.CardStatement
import erp.core.budget.*
import erp.core.io.CsvExport
import erp.core.model.StatementTransaction
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import erp.app.ui.*
import erp.core.analysis.MerchantNormalizer
import erp.core.model.Money
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.text.TrText
import erp.core.text.L10n
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus

private fun periodKey(st: CardStatement) = "${st.statementDate.year}-${(st.statementDate.month.ordinal + 1).toString().padStart(2, '0')}"

private enum class SortMode(private val text: () -> String) {
    NEWEST({ tr("En yeni", "Newest first") }),
    OLDEST({ tr("En eski", "Oldest first") }),
    AMOUNT_DESC({ tr("Tutar: yüksekten düşüğe", "Amount: high to low") }),
    AMOUNT_ASC({ tr("Tutar: düşükten yükseğe", "Amount: low to high") }),
    MERCHANT({ tr("İşyeri adı (A–Z)", "Merchant (A–Z)") }),
    CATEGORY({ tr("Kategori (en çok harcanan önce)", "Category (most spent first)") });

    val label get() = text()
    val byDate get() = this == NEWEST || this == OLDEST
}

/** Tarih aralığı: bugüne göre hesaplanır; tek seçim. */
private enum class DateRange(private val text: () -> String) {
    ALL({ tr("Tümü", "All") }), WEEK({ tr("Son 7 gün", "Last 7 days") }), DAYS30({ tr("Son 30 gün", "Last 30 days") }),
    THIS_MONTH({ tr("Bu ay", "This month") }), LAST_MONTH({ tr("Geçen ay", "Last month") }),
    DAYS90({ tr("Son 3 ay", "Last 3 months") }), THIS_YEAR({ tr("Bu yıl", "This year") });

    val label get() = text()

    fun contains(d: kotlinx.datetime.LocalDate, today: kotlinx.datetime.LocalDate): Boolean {
        val days = d.daysUntil(today)
        val thisMonth = kotlinx.datetime.LocalDate(today.year, today.month, 1)
        val lastMonth = thisMonth.minus(kotlinx.datetime.DatePeriod(months = 1))
        return when (this) {
            ALL -> true
            WEEK -> days in 0..6
            DAYS30 -> days in 0..29
            DAYS90 -> days in 0..89
            THIS_MONTH -> d >= thisMonth && d <= today
            LAST_MONTH -> d >= lastMonth && d < thisMonth
            THIS_YEAR -> d.year == today.year && d <= today
        }
    }
}

/** Tutar aralığı (mutlak değer, kuruş); tek seçim. */
private enum class AmountRange(private val text: () -> String, private val range: LongRange) {
    ALL({ tr("Tümü", "All") }, 0L..Long.MAX_VALUE),
    SMALL({ tr("100 TL altı", "Under 100 TL") }, 0L..9_999L),
    // Etiketteki üst sınır dahil: tam 500 TL "100–500"de, tam 2.000 TL "500–2.000"de
    MID({ "100–500 TL" }, 10_000L..50_000L),
    LARGE({ "500–2.000 TL" }, 50_001L..200_000L),
    HUGE({ tr("2.000 TL üstü", "Over 2,000 TL") }, 200_001..Long.MAX_VALUE);

    val label get() = text()
    fun contains(m: Money) = m.abs().minor in range
}

/** İşlemin özelliği; birden çok seçilirse hepsini taşıyanlar gösterilir. */
private enum class Feature(private val text: () -> String) {
    INSTALLMENT({ tr("Taksitli", "Installments") }), FOREIGN({ tr("Dövizli", "Foreign currency") }),
    NOTED({ tr("Notlu / etiketli", "With note / tag") }), LIVE({ tr("Henüz ekstrede değil", "Not on a statement yet") });

    val label get() = text()
}

@Composable
fun TransactionsScreen(state: AppState) {
    var query by remember { mutableStateOf("") }
    var types by remember { mutableStateOf(emptySet<TxType>()) }
    var sort by remember { mutableStateOf(SortMode.NEWEST) }
    var range by remember { mutableStateOf(DateRange.ALL) }
    var amountRange by remember { mutableStateOf(AmountRange.ALL) }
    var features by remember { mutableStateOf(emptySet<Feature>()) }
    var showFilters by remember { mutableStateOf(false) }
    var categories by remember { mutableStateOf(emptySet<SpendCategory>()) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var limit by remember { mutableStateOf(PAGE) }
    val cards = state.cardFilters
    val periods = state.periodFilters

    // Liste ve satır başına pahalı aramalar (kategori, işyeri adı, not, kart adı) yalnızca veri değişince yapılır;
    // arama kutusundaki her harfte binlerce işlemi baştan taramak yazmayı takıldırıyordu
    val statements = remember(state.language, state.statementRevision) { state.statements.toList() }
    // Aynı işlem iki ekstrede görünürse (güncel hareketler + ekstre) bir kez listelenir ve sayılır
    val all = remember(statements) { erp.core.budget.BudgetPlanner.uniqueTransactionRows(statements) }
    val d = state.data
    val info = remember(all, d.categoryRules, d.merchantAliases, d.txNotes, state.cardLabels, L10n.language) {
        all.map { (st, tx) ->
            val note = state.noteOf(st.cardKey(), tx)
            val merchant = state.merchantName(tx.description)
            RowInfo(state.categoryOf(tx), merchant, note,
                TrText.fold(tx.description + " " + merchant + " " + state.cardName(st) + " " + (note?.let { it.note + " " + it.tags.joinToString(" ") } ?: "")))
        }
    }
    val q = TrText.fold(query.trim())
    val rowIdx: List<Int> = remember(info, q, types, cards, periods, categories, tags, range, amountRange, features, sort, state.today) {
        all.indices.filter { i ->
            val (st, tx) = all[i]; val r = info[i]
            (types.isEmpty() || tx.type in types) &&
                // Kartın güncel hareketleri (liveOf) de o kartın filtresinde görünür
                (cards.isEmpty() || st.cardKey() in cards || st.liveOf in cards) &&
                (periods.isEmpty() || periodKey(st) in periods) &&
                (categories.isEmpty() || r.category in categories) &&
                (tags.isEmpty() || r.note?.tags.orEmpty().any { it in tags }) &&
                range.contains(tx.date, state.today) && amountRange.contains(tx.amount) &&
                features.all { f -> has(st, tx, r, f) } &&
                (q.isEmpty() || q in r.search)
        }.let { list ->
            when (sort) {
                SortMode.NEWEST -> list.sortedByDescending { all[it].second.date }
                SortMode.OLDEST -> list.sortedBy { all[it].second.date }
                SortMode.AMOUNT_DESC -> list.sortedByDescending { all[it].second.amount.abs().minor }
                SortMode.AMOUNT_ASC -> list.sortedBy { all[it].second.amount.abs().minor }
                SortMode.MERCHANT -> list.sortedWith(compareBy<Int> { TrText.fold(info[it].merchant) }.thenByDescending { all[it].second.date })
                SortMode.CATEGORY -> {
                    val totals = list.groupBy { info[it].category }.mapValues { (_, l) -> l.sumOf { all[it].second.amount.minor } }
                    list.sortedWith(compareByDescending<Int> { totals[info[it].category] ?: 0L }
                        .thenBy { info[it].category.ordinal }.thenByDescending { all[it].second.date })
                }
            }
        }
    }
    val rows = remember(rowIdx) { rowIdx.map { all[it] } }
    // Filtre çiplerindeki sayılar tek geçişte
    val counts = remember(info) {
        Counts(
            features = Feature.entries.associateWith { f -> all.indices.count { has(all[it].first, all[it].second, info[it], f) } },
            types = all.groupingBy { it.second.type }.eachCount(),
            cards = all.groupingBy { it.first.cardKey() }.eachCount(),
            periods = all.groupingBy { periodKey(it.first) }.eachCount(),
            categories = info.groupingBy { it.category }.eachCount(),
        )
    }
    val filterCount = types.size + cards.size + periods.size + categories.size + tags.size + features.size +
        (if (range != DateRange.ALL) 1 else 0) + (if (amountRange != AmountRange.ALL) 1 else 0)
    val activeFilters = filterCount + (if (q.isEmpty()) 0 else 1)
    LaunchedEffect(activeFilters, query, sort, range, amountRange) { limit = PAGE }

    ScreenScaffold(erp.app.Screen.TRANSACTIONS.title, tr("${rows.size} / ${all.size} işlem · ${statements.size} ekstre", "${rows.size} / ${all.size} transactions · ${statements.size} statements"), actions = {
        if (activeFilters > 0) ActionChip(Ico.Close, tr("Filtreleri temizle ($activeFilters)", "Clear filters ($activeFilters)"), {
            types = emptySet(); state.cardFilters = emptySet(); state.periodFilters = emptySet(); categories = emptySet(); tags = emptySet(); query = ""
            range = DateRange.ALL; amountRange = AmountRange.ALL; features = emptySet()
        }, Semantic.danger)
        if (state.fileImport) ActionChip(Ico.Table, tr("CSV içe aktar", "Import CSV"), state.importCsv)
        if (state.fileExport) ActionChip(Ico.Download, tr("Dışa aktar (${rows.size})", "Export (${rows.size})"), {
            state.saveTextFile("islemler-${state.today}.csv", CsvExport.transactions(rows.map { (st, tx) ->
                CsvExport.TxRow(state.cardName(st), tx, state.categoryOf(tx), state.merchantName(tx.description), state.noteOf(st.cardKey(), tx))
            }))
        })
    }) {
        val compact = LocalCompact.current
        Panel(padding = if (compact) 14.dp else 20.dp) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickField(query, { query = it }, tr("Ara: market, uber, apple, kart adı…", "Search: grocery, uber, apple, card name…"), onSubmit = {}, leading = Ico.Search,
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f))
                if (!compact) Spacer(Modifier.width(16.dp)) else Spacer(Modifier.fillMaxWidth())
                SortMenu(SortMode.entries, sort, { it.label }) { sort = it }
                if (compact) {
                    Spacer(Modifier.width(8.dp))
                    ActionChip(Ico.Filter, if (filterCount > 0) tr("Filtreler · $filterCount", "Filters · $filterCount") else tr("Filtreler", "Filters"),
                        { showFilters = !showFilters }, filled = showFilters || filterCount > 0)
                }
            }
            if (!compact || showFilters) {
            Spacer(Modifier.height(10.dp))
            SingleFilterLine(tr("Tarih", "Date"), DateRange.entries, range, { it.label }) { range = it }
            SingleFilterLine(tr("Tutar", "Amount"), AmountRange.entries, amountRange, { it.label }) { amountRange = it }
            val presentFeatures = Feature.entries.filter { (counts.features[it] ?: 0) > 0 }
            if (presentFeatures.isNotEmpty()) FilterLine(tr("Özellik", "Feature"), presentFeatures, features, { it.label },
                onToggle = { f -> features = features.toggle(f) }, onClear = { features = emptySet() },
                count = { f -> counts.features[f] ?: 0 })
            val presentTypes = TxType.entries.filter { it in counts.types }
            FilterLine(tr("Tür", "Type"), presentTypes, types, { it.label }, onToggle = { t -> types = types.toggle(t) }, onClear = { types = emptySet() },
                count = { t -> counts.types[t] ?: 0 })
            val cardList = statements.distinctBy { it.cardKey() }.sortedBy { it.bank.ordinal }
            FilterLine(tr("Kart", "Card"), cardList.map { it.cardKey() }, cards, { k -> state.cardName(cardList.first { it.cardKey() == k }) },
                onToggle = { k -> state.cardFilters = cards.toggle(k) }, onClear = { state.cardFilters = emptySet() },
                dot = { k -> cardList.first { it.cardKey() == k }.bank.gradient[1] },
                count = { k -> counts.cards[k] ?: 0 })
            val presentCats = counts.categories
            FilterLine(tr("Kategori", "Category"), SpendCategory.entries.filter { it in presentCats }, categories, { it.label },
                onToggle = { c -> categories = categories.toggle(c) }, onClear = { categories = emptySet() },
                dot = { it.color }, count = { presentCats[it] ?: 0 })
            val tagList = state.allTags
            if (tagList.isNotEmpty()) FilterLine(tr("Etiket", "Tag"), tagList, tags, { "#$it" }, onToggle = { t -> tags = tags.toggle(t) }, onClear = { tags = emptySet() },
                count = { t -> state.data.txNotes.values.count { t in it.tags } })
            val periodList = statements.map(::periodKey).distinct().sortedDescending()
            if (periodList.size > 1 || periods.isNotEmpty()) FilterLine(tr("Ekstre dönemi", "Statement period"), periodList, periods,
                { p -> statements.first { periodKey(it) == p }.statementDate.monthLabel() },
                onToggle = { p -> state.periodFilters = periods.toggle(p) }, onClear = { state.periodFilters = emptySet() },
                count = { p -> counts.periods[p] ?: 0 })
            }
        }
        Spacer(Modifier.height(16.dp))
        ResponsiveRow(compactColumns = 2) {
            val spend = rows.filter { it.second.type == TxType.PURCHASE || it.second.type == TxType.CASH_ADVANCE }.map { it.second.amount }.sum()
            val credit = rows.filter { it.second.type == TxType.PAYMENT || it.second.type == TxType.REFUND }.map { it.second.amount }.sum().abs()
            val cost = rows.filter { it.second.type == TxType.INTEREST || it.second.type == TxType.TAX || it.second.type == TxType.FEE }.map { it.second.amount }.sum()
            Kpi(tr("Harcama", "Spending"), spend, Modifier.cell(), icon = Ico.Card, hint = tr("${rows.count { it.second.type == TxType.PURCHASE }} alışveriş", "${rows.count { it.second.type == TxType.PURCHASE }} purchases"))
            Kpi(tr("Ödeme + iade", "Payments + refunds"), credit, Modifier.cell(), icon = Ico.ArrowDown, accent = Semantic.positive, valueColor = Semantic.positive,
                hint = tr("${rows.count { it.second.type == TxType.PAYMENT || it.second.type == TxType.REFUND }} işlem", "${rows.count { it.second.type == TxType.PAYMENT || it.second.type == TxType.REFUND }} transactions"))
            Kpi(tr("Faiz + vergi + ücret", "Interest + tax + fees"), cost, Modifier.cell(), icon = Ico.Percent, accent = Semantic.danger,
                valueColor = if (cost.isZero) Color.Unspecified else Semantic.danger, hint = tr("borç kullanmanın maliyeti", "cost of borrowing"))
        }
        Spacer(Modifier.height(16.dp))
        if (rows.isEmpty()) Panel { Hint(tr("Bu filtrelere uyan işlem yok.", "No transactions match these filters.")) }
        Panel(padding = 0.dp) {
            val visible = rowIdx.take(limit)
            fun groupOf(i: Int): String = when (sort) {
                SortMode.NEWEST, SortMode.OLDEST -> all[i].second.date.long()
                SortMode.MERCHANT -> info[i].merchant
                SortMode.CATEGORY -> info[i].category.label
                SortMode.AMOUNT_DESC -> tr("En yüksek tutardan başlayarak", "Starting from the highest amount")
                SortMode.AMOUNT_ASC -> tr("En düşük tutardan başlayarak", "Starting from the lowest amount")
            }
            // Grup toplamı görünen satırlardan değil grubun tamamından (sayfa sınırı bir günü bölebilir); kart borcu
            // ödemeleri harcama toplamını eksiye çekmesin diye katılmaz
            val totals = remember(rowIdx, sort, L10n.language) {
                rowIdx.filter { all[it].second.type != TxType.PAYMENT }.groupBy(::groupOf).mapValues { (_, l) -> l.map { all[it].second.amount }.sum() }
            }
            visible.groupBy(::groupOf).forEach { (label, items) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text((totals[label] ?: Money.ZERO).fmt(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items.forEach { i ->
                    // Satır kimliği işlemin listedeki yeri: sıralama / filtre değişince açık not kutusu başka işleme geçmesin
                    key(i) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        TxRow(state, all[i].first, all[i].second, showDate = !sort.byDate)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
            if (rows.size > limit) Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                ActionChip(Ico.ArrowDown, tr("${minOf(PAGE, rows.size - limit)} işlem daha göster (${rows.size - limit} kaldı)", "Show ${minOf(PAGE, rows.size - limit)} more (${rows.size - limit} left)"), { limit += PAGE })
                Spacer(Modifier.width(8.dp))
                ActionChip(Ico.Layers, tr("Tümünü göster", "Show all"), { limit = rows.size })
            }
        }
    }
}

/** Uzun listelerde çizimi hızlı tutmak için işlemler sayfa sayfa gösterilir. */
private const val PAGE = 150

@Composable
private fun TxRow(state: AppState, st: CardStatement, tx: StatementTransaction, showDate: Boolean) {
    val card = st.cardKey()
    val note = state.noteOf(card, tx)
    var editingNote by remember { mutableStateOf(false) }
    val isSpend = tx.type == TxType.PURCHASE || tx.type == TxType.REFUND || tx.type == TxType.CASH_ADVANCE
    val cat = state.categoryOf(tx)
    val compact = LocalCompact.current
    Column {
        HoverRow(Modifier.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 4.dp)) { hovered ->
            IconTile(if (isSpend && tx.installment == null) cat.icon else txIcon(tx.type, tx.installment != null),
                if (isSpend) cat.color else tx.type.tint, if (compact) 30.dp else 34.dp)
            Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                if (isSpend) InlineText(state.merchantName(tx.description), { state.setMerchantAlias(tx.description, it) },
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), width = 360.dp)
                else Text(tx.description, fontWeight = FontWeight.Medium)
                Text(
                    listOfNotNull(if (showDate) tx.date.short() else null, state.cardName(st), tx.description, tx.foreign?.let { "${it.amount} ${it.currency}" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (compact) 2 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                if (note != null && !note.isEmpty && !editingNote) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                    if (note.note.isNotBlank()) { Icon(Ico.Note, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp))
                        Text(note.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)) }
                    note.tags.forEach { t -> Pill("#$t", MaterialTheme.colorScheme.tertiary); Spacer(Modifier.width(4.dp)) }
                }
            }
            RowActions(hovered) {
                IconAction(Ico.Note, if (note == null) tr("Not / etiket ekle", "Add note / tag") else tr("Notu düzenle", "Edit note"), { editingNote = !editingNote })
                if (tx.type == TxType.PURCHASE && tx.installment == null) IconAction(Ico.Repeat, tr("Abonelik yap", "Make subscription"), {
                    val name = state.merchantName(tx.description)
                    state.saveSubscription(
                        Subscription(id = newId(), name = name, amount = tx.amount, renewalAnchor = tx.date,
                            paymentMethod = state.cardName(st), matchText = MerchantNormalizer.normalize(tx.description)),
                        tr("$name abonelik olarak eklendi", "$name added as a subscription"),
                    )
                }, Color(0xFF6E56CF))
                Spacer(Modifier.width(6.dp))
            }
            if (!compact) TxBadges(state, tx, cat, isSpend)
            Text(
                displayAmount(tx.amount), fontWeight = FontWeight.SemiBold, modifier = Modifier.width(if (compact) 96.dp else 120.dp).padding(end = 6.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                color = if (tx.amount.isNegative) Semantic.positive else Color.Unspecified,
            )
        }
        // Telefonda kategori ve rozetler adın altında ayrı satırda
        if (compact && (isSpend || tx.installment != null || tx.type != TxType.PURCHASE))
            Row(Modifier.padding(start = 50.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { TxBadges(state, tx, cat, isSpend) }
        if (editingNote) NoteEditor(state, note) { n -> state.setNote(card, tx, n); editingNote = false }
    }
}

@Composable
private fun TxBadges(state: AppState, tx: StatementTransaction, cat: SpendCategory, isSpend: Boolean) {
    if (isSpend) { CategoryChip(state, tx, cat); Spacer(Modifier.width(8.dp)) }
    tx.installment?.let { Pill(tr("Taksit ${it.current}/${it.total}", "Installment ${it.current}/${it.total}"), MaterialTheme.colorScheme.primary, Ico.Layers); Spacer(Modifier.width(8.dp)) }
    if (tx.type != TxType.PURCHASE) { Pill(tx.type.label, tx.type.tint); Spacer(Modifier.width(8.dp)) }
}

/** Kategori rozeti: tıklayınca liste açılır; seçim aynı işyerinin tüm işlemlerine uygulanır ve öğrenilir. */
@Composable
private fun CategoryChip(state: AppState, tx: StatementTransaction, cat: SpendCategory) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(cat.color.copy(alpha = 0.12f))
                .clickable { open = true }.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(cat.icon, null, Modifier.size(13.dp), tint = cat.color)
            Spacer(Modifier.width(5.dp))
            Text(cat.label, style = MaterialTheme.typography.labelMedium, color = cat.color)
        }
        DropdownMenu(open, { open = false }) {
            SpendCategory.entries.filter { it != SpendCategory.FINANCE }.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c.label, fontWeight = if (c == cat) FontWeight.SemiBold else FontWeight.Normal) },
                    leadingIcon = { Icon(c.icon, null, Modifier.size(16.dp), tint = c.color) },
                    trailingIcon = if (c == cat) { { Icon(Ico.Check, null, Modifier.size(16.dp)) } } else null,
                    onClick = { open = false; if (c != cat) state.setCategory(tx, c) },
                )
            }
        }
    }
}

/** Satırın altında açılan not + etiket kutusu. Etiketler virgülle ya da # ile ayrılır. */
@Composable
private fun NoteEditor(state: AppState, existing: TxNote?, onSave: (TxNote) -> Unit) {
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var tagText by remember { mutableStateOf(existing?.tags?.joinToString(", ") ?: "") }
    fun save() = onSave(TxNote(note.trim(), tagText.split(',', '#').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()))
    val compact = LocalCompact.current
    FlowRow(Modifier.fillMaxWidth().padding(start = if (compact) 12.dp else 60.dp, end = if (compact) 12.dp else 20.dp, bottom = 10.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickField(note, { note = it }, tr("Not: iş yemeği, Ali'ye fatura edilecek…", "Note: business lunch, to invoice Ali…"), ::save, if (compact) Modifier.fillMaxWidth() else Modifier.weight(2f), leading = Ico.Note)
        QuickField(tagText, { tagText = it }, tr("Etiketler: iş, tatil", "Tags: work, holiday"), ::save, Modifier.weight(1f), leading = Ico.Tag)
        ActionChip(Ico.Check, tr("Kaydet", "Save"), ::save, filled = true)
    }
    val suggestions = state.allTags.filter { it !in tagText }.take(6)
    if (suggestions.isNotEmpty()) FlowRow(
        Modifier.padding(start = if (compact) 12.dp else 60.dp, end = 12.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Hint(tr("Sık kullanılanlar:", "Frequent:"))
        suggestions.forEach { t -> Text("#$t", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { tagText = (tagText.trim().trimEnd(',') + if (tagText.isBlank()) t else ", $t") }) }
    }
}

private fun txIcon(t: TxType, installment: Boolean) = when {
    installment -> Ico.Layers
    t == TxType.PAYMENT -> Ico.ArrowDown
    t == TxType.REFUND -> Ico.Undo
    t == TxType.INTEREST -> Ico.Percent
    t == TxType.TAX -> Ico.Building
    t == TxType.FEE -> Ico.Receipt
    t == TxType.CASH_ADVANCE -> Ico.Wallet
    else -> Ico.Card
}

private fun <T> Set<T>.toggle(v: T) = if (v in this) this - v else this + v

/** İşlemin önceden hesaplanmış kategori, işyeri adı, not ve arama metni. */
private class RowInfo(val category: SpendCategory, val merchant: String, val note: erp.core.budget.TxNote?, val search: String)

private class Counts(
    val features: Map<Feature, Int>, val types: Map<TxType, Int>, val cards: Map<String, Int>,
    val periods: Map<String, Int>, val categories: Map<SpendCategory, Int>,
)

private fun has(st: CardStatement, tx: StatementTransaction, r: RowInfo, f: Feature) = when (f) {
    Feature.INSTALLMENT -> tx.installment != null
    Feature.FOREIGN -> tx.foreign != null
    Feature.NOTED -> r.note?.isEmpty == false
    Feature.LIVE -> st.liveOf != null
}

/** Tek seçimli filtre satırı (tarih ve tutar aralığı gibi); ilk seçenek "Tümü"dür. */
@Composable
private fun <T> SingleFilterLine(label: String, options: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    val compact = LocalCompact.current
    val items: @Composable () -> Unit = {
        options.forEach { o ->
            FilterChip(o == selected, { onSelect(o) }, label = { Text(text(o)) },
                leadingIcon = if (o == selected && o != options.first()) { { Icon(Ico.Check, null, Modifier.size(16.dp)) } } else null)
        }
    }
    if (compact) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items() }
        }
    } else {
        FlowRow(Modifier.padding(vertical = 3.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) { items() }
        }
    }
}

/** Bir filtre satırı: birden çok seçenek aynı anda seçilebilir; hiçbiri seçili değilse hepsi gösterilir. */
@Composable
private fun <T> FilterLine(
    label: String, options: List<T>, selected: Set<T>, text: (T) -> String,
    onToggle: (T) -> Unit, onClear: () -> Unit, count: (T) -> Int, dot: ((T) -> Color)? = null,
) {
    val compact = LocalCompact.current
    val items: @Composable () -> Unit = {
        FilterChip(selected.isEmpty(), onClear, label = { Text(tr("Tümü", "All")) })
        options.forEach { o ->
            val on = o in selected
            FilterChip(
                on, { onToggle(o) },
                label = { Text("${text(o)}  ${count(o)}") },
                leadingIcon = when {
                    on -> { { Icon(Ico.Check, null, Modifier.size(16.dp)) } }
                    dot != null -> { { Dot(dot(o)) } }
                    else -> null
                },
            )
        }
    }
    if (compact) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items() }
        }
    } else {
        FlowRow(Modifier.padding(vertical = 3.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) { items() }
        }
    }
}

/** Borcu azaltan tutarları "+" ile gösterir (bankacılık uygulamalarındaki gibi). */
fun displayAmount(m: Money) = if (m.isNegative) "+" + m.abs().fmt() else m.fmt()
