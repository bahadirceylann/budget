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
import erp.app.Dialog
import erp.app.ui.*
import erp.core.analysis.daysBetween
import erp.core.budget.*
import kotlinx.datetime.LocalDate
import erp.core.model.sum
import kotlin.math.roundToInt

@Composable
fun SubscriptionsScreen(state: AppState) {
    var subSort by remember { mutableStateOf(SubSort.RENEWAL) }
    val data = state.data
    val active = data.subscriptions.filter { it.active }
    val monthlyTry = active.mapNotNull { state.toTry(it.monthlyAmount, it.currency) }.sum()
    val missingRate = active.any { state.toTry(it.amount, it.currency) == null }
    val upcoming = active.filter { daysBetween(state.today, it.nextRenewal(state.today)) <= 30 }

    ScreenScaffold(erp.app.Screen.SUBSCRIPTIONS.title, actions = {
        ActionChip(Ico.Plus, tr("Yeni abonelik", "New subscription"), { state.dialog = Dialog.SubscriptionForm(null) }, filled = true)
    }) {
        ResponsiveRow(compactColumns = 2) {
            Kpi(tr("Aktif abonelik", "Active subscriptions"), null, Modifier.cell(), text = "${active.size}", icon = Ico.Repeat, accent = Color(0xFF6E56CF),
                hint = tr("${data.subscriptions.size - active.size} duraklatılmış", "${data.subscriptions.size - active.size} paused"))
            Kpi(tr("Aylık toplam", "Monthly total"), monthlyTry, Modifier.cell(), icon = Ico.Calendar,
                hint = if (missingRate) tr("Bazı dövizli abonelikler için kur girilmedi", "No exchange rate for some foreign-currency subscriptions") else tr("TL karşılığı", "in TL"))
            Kpi(tr("Yıllık toplam", "Yearly total"), monthlyTry * 12, Modifier.cell(), icon = Ico.Wallet, accent = Color(0xFFF76B15))
            Kpi(tr("30 gün içinde yenilenecek", "Renewing within 30 days"), upcoming.mapNotNull { state.toTry(it.amount, it.currency) }.sum(), Modifier.cell(),
                icon = Ico.Clock, accent = Semantic.warning, hint = tr("${upcoming.size} abonelik", "${upcoming.size} subscriptions"))
        }
        Spacer(Modifier.height(16.dp))

        // Hızlı ekleme + kurlar tek satırda
        val compact = LocalCompact.current
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var quick by remember { mutableStateOf("") }
            QuickField(quick, { quick = it }, if (compact) tr("Hızlı ekle: Spotify 59,99", "Quick add: Spotify 59.99") else tr("Hızlı ekle: ad ve tutar yazıp Enter'a basın — ör. Spotify 59,99 ya da ChatGPT 20 usd", "Quick add: type a name and amount, then press Enter — e.g. Spotify 59.99 or ChatGPT 20 usd"), leading = Ico.Plus,
                modifier = if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f), onSubmit = {
                    val e = QuickEntry.parse(quick)
                    if (e == null) state.notify(tr("Ad ve tutar yazın, ör. \"Netflix 229,99\"", "Type a name and amount, e.g. \"Netflix 229.99\""))
                    else {
                        state.saveSubscription(
                            Subscription(id = newId(), name = e.name, amount = e.amount, currency = e.currency, cycle = e.cycle ?: Cycle.MONTHLY, renewalAnchor = state.today),
                            tr("${e.name} eklendi", "${e.name} added"),
                        )
                        quick = ""
                    }
                })
            Hint(tr("Kur:", "Rate:"))
            listOf(Currency.USD, Currency.EUR).forEach { c ->
                FxRateField(state, c, "1 ${c.symbol} =", Modifier.width(adaptive(156.dp, 136.dp)))
            }
        }
        Spacer(Modifier.height(16.dp))

        // Tüm ekstreleri tarar: hızlı ekleme kutusundaki her harfte değil, yalnızca veri değişince
        val suggestions = remember(state.language, state.statementRevision, data) { Detector.subscriptions(state.statements, data) }
        if (suggestions.isNotEmpty()) {
            val names = remember { mutableStateMapOf<String, String>() }
            // Fiyat güncellemesi önerisi mevcut aboneliğin tutarını değiştirir (yeni abonelik eklemez)
            fun toSub(s: SubscriptionSuggestion) = s.updates?.let { id -> data.subscriptions.firstOrNull { it.id == id } }
                ?.withPrice(s.amount, s.lastDate)
                ?: Subscription(
                    id = newId(), name = names[s.key] ?: s.name, amount = s.amount, renewalAnchor = s.lastDate, category = s.category,
                    paymentMethod = s.paymentMethod, matchText = s.matchText,
                )
            Panel {
                SectionTitle(tr("Ekstrelerden bulunanlar (${suggestions.size})", "Found in statements (${suggestions.size})"), icon = Ico.Sparkle) {
                    ActionChip(Ico.Check, tr("Tümünü ekle", "Add all"), {
                        val subs = suggestions.map(::toSub)
                        val ids = subs.map { it.id }.toSet()
                        state.update(tr("${subs.size} abonelik eklendi", "${subs.size} subscriptions added")) { d -> d.copy(subscriptions = d.subscriptions.filter { it.id !in ids } + subs) }
                    })
                }
                Hint(tr("Adın üzerine tıklayıp eklemeden önce değiştirebilirsiniz (ör. \"Apple\" → \"iCloud 200 GB\").", "Tap a name to change it before adding (e.g. \"Apple\" → \"iCloud 200 GB\")."))
                Spacer(Modifier.height(6.dp))
                suggestions.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val detail = tr("${s.category.label} · ${s.paymentMethod} · son ${if (compact) s.lastDate.short() else s.lastDate.long()}", "${s.category.label} · ${s.paymentMethod} · last ${if (compact) s.lastDate.short() else s.lastDate.long()}") +
                        (s.foreign?.let { " · ${it.amount} ${it.currency}" } ?: "") +
                        (if (!s.knownService) tr(" · ${s.occurrences} kez tekrarlandı", " · repeated ${s.occurrences} times") else "") +
                        (s.updates?.let { id -> data.subscriptions.firstOrNull { it.id == id } }?.let { old ->
                            tr(" · fiyat değişti: ${old.amount.fmt()} → ${s.amount.fmt()}", " · price changed: ${old.amount.fmt()} → ${s.amount.fmt()}") } ?: "")
                    if (compact) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconTile(s.category.icon, s.category.color, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    InlineText(names[s.key] ?: s.name, { names[s.key] = it },
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), width = 180.dp)
                                    Hint("  $detail")
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(s.amount.fmt(), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 46.dp, top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                IconAction(Ico.Close, tr("Abonelik değil", "Not a subscription"), { state.update(tr("Öneri gizlendi", "Suggestion hidden")) { it.copy(dismissedSuggestions = it.dismissedSuggestions + s.key) } })
                                Spacer(Modifier.width(6.dp))
                                ActionChip(Ico.Plus, tr("Ekle", "Add"), { val sub = toSub(s); state.saveSubscription(sub, "${sub.name} eklendi") })
                            }
                        }
                    } else {
                        HoverRow { hovered ->
                            IconTile(s.category.icon, s.category.color, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                InlineText(names[s.key] ?: s.name, { names[s.key] = it }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), width = 320.dp)
                                Hint("  $detail")
                            }
                            Text(s.amount.fmt(), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp))
                            IconAction(Ico.Close, tr("Abonelik değil", "Not a subscription"), { state.update(tr("Öneri gizlendi", "Suggestion hidden")) { it.copy(dismissedSuggestions = it.dismissedSuggestions + s.key) } },
                                if (hovered) Semantic.danger else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            ActionChip(Ico.Plus, tr("Ekle", "Add"), { val sub = toSub(s); state.saveSubscription(sub, "${sub.name} eklendi") })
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
                    Text(tr("Aboneliklerim", "My subscriptions"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (!compact) { Hint(tr("Ada ya da tutara tıklayıp yerinde değiştirin", "Tap the name or amount to edit in place")); Spacer(Modifier.width(12.dp)) }
                    if (!compact && data.subscriptions.size > 1) SortMenu(SubSort.entries, subSort, { it.label }) { subSort = it }
                }
                if (compact && data.subscriptions.size > 1) Box(Modifier.padding(start = 16.dp, bottom = 12.dp)) {
                    SortMenu(SubSort.entries, subSort, { it.label }) { subSort = it }
                }
                val monthly = { s: Subscription -> (state.toTry(s.monthlyAmount, s.currency) ?: s.monthlyAmount).minor }
                val sorted = data.subscriptions.sortedWith(when (subSort) {
                    SubSort.RENEWAL -> compareBy({ !it.active }, { it.nextRenewal(state.today) })
                    SubSort.COST_DESC -> compareBy<Subscription>({ !it.active }).thenByDescending(monthly)
                    SubSort.COST_ASC -> compareBy<Subscription>({ !it.active }).thenBy(monthly)
                    SubSort.NAME -> compareBy({ !it.active }, { erp.core.text.TrText.fold(it.name) })
                    SubSort.CATEGORY -> compareBy({ !it.active }, { it.category.ordinal }, { it.nextRenewal(state.today) })
                    SubSort.NEWEST -> compareBy<Subscription>({ !it.active }).thenByDescending { it.renewalAnchor }
                })
                if (sorted.isEmpty()) Hint(tr("Henüz abonelik yok. Yukarıdaki önerilerden ya da hızlı ekleme kutusundan ekleyebilirsiniz.", "No subscriptions yet. Add from the suggestions above or the quick add box."), Modifier.padding(20.dp))
                sorted.forEach { s ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    key(s.id) { SubscriptionRow(state, s) }
                }
            }
            Panel(Modifier.cell()) {
                SectionTitle(tr("Kategoriye göre (aylık)", "By category (monthly)"))
                val byCat = active.groupBy { it.category }
                    .mapValues { (_, l) -> l.mapNotNull { state.toTry(it.monthlyAmount, it.currency) }.sum() }
                    .entries.filter { it.value.minor > 0 }.sortedByDescending { it.value }
                if (byCat.isEmpty()) Hint("—")
                else {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Donut(byCat.map { it.value.minor.toFloat() to it.key.color }, Modifier.size(adaptive(170.dp, 140.dp)), stroke = adaptive(18.dp, 14.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Hint(tr("aylık", "monthly"))
                            AnimatedMoney(monthlyTry, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    byCat.forEach { (cat, amt) ->
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconTile(cat.icon, cat.color, 26.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(cat.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(amt.fmt(), fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionRow(state: AppState, s: Subscription) {
    val next = s.nextRenewal(state.today)
    val days = daysBetween(state.today, next)
    val faded = if (s.active) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant
    val compact = LocalCompact.current
    HoverRow(Modifier.padding(horizontal = adaptive(14.dp, 10.dp), vertical = 6.dp)) { hovered ->
        IconTile(s.category.icon, if (s.active) s.category.color else MaterialTheme.colorScheme.onSurfaceVariant, adaptive(38.dp, 32.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                InlineText(s.name, { state.saveSubscription(s.copy(name = it), tr("Ad değiştirildi: ${s.name} → $it", "Renamed: ${s.name} → $it")) },
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = faded, width = 280.dp)
                s.priceChangePercent?.let { p ->
                    Spacer(Modifier.width(6.dp))
                    Pill(tr("${if (p > 0) "+" else ""}%${p.roundToInt()} fiyat", "${if (p > 0) "+" else ""}${p.roundToInt()}% price"), if (p > 0) Semantic.danger else Semantic.positive, if (p > 0) Ico.ArrowUp else Ico.ArrowDown)
                }
                if (!s.active) { Spacer(Modifier.width(6.dp)); Pill(tr("Duraklatıldı", "Paused"), MaterialTheme.colorScheme.onSurfaceVariant, Ico.Pause) }
                s.trialEnd?.takeIf { it >= state.today }?.let { t ->
                    Spacer(Modifier.width(6.dp))
                    Pill(tr("Deneme · ${t.short()}'de ücretliye dönüyor", "Trial · paid from ${t.short()}"), Semantic.warning, Ico.Clock)
                }
                val check = remember(state.language, state.statementRevision, s) { ChargeCheck.check(s, state.statements.toList()) }
                when (check?.result) {
                    ChargeCheck.Result.MISSING -> { Spacer(Modifier.width(6.dp)); Pill(tr("Son ekstrede çekilmemiş", "Not charged on last statement"), Semantic.warning, Ico.Alert) }
                    ChargeCheck.Result.DOUBLE -> { Spacer(Modifier.width(6.dp)); Pill(tr("Son ekstrede ${check.count} kez çekilmiş", "Charged ${check.count} times on last statement"), Semantic.danger, Ico.Alert) }
                    else -> {}
                }
            }
            val dayText = when (s.cycle) {
                Cycle.MONTHLY -> tr("her ayın ${erp.core.text.TrText.possessive(next.day)}", "monthly on the ${erp.core.text.ordinal(next.day)}")
                Cycle.YEARLY -> tr("her yıl ${next.short()}", "yearly on ${next.short()}")
                else -> s.cycle.label
            }
            Hint("  " + listOfNotNull(s.category.label, dayText, s.paymentMethod).joinToString(" · "))
            if (compact && s.active) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                DatePick(next, state.today, { state.moveSubscription(s, next, it) }, tr("Tahsil tarihi (sonrakiler de kayar)", "Charge date (later ones shift too)")) { open ->
                    DateChip(next.short(), MaterialTheme.colorScheme.onSurface, onClick = open)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (days == 0) tr("bugün", "today") else tr("$days gün", "$days days"), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = if (days <= 3) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        RowActions(hovered) {
            IconAction(if (s.active) Ico.Pause else Ico.Play, if (s.active) tr("Duraklat", "Pause") else tr("Sürdür", "Resume"), { state.toggleSubscription(s) })
            IconAction(Ico.Edit, tr("Tüm ayrıntılar", "All details"), { state.dialog = Dialog.SubscriptionForm(s) })
            IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteSubscription(s) }, Semantic.danger)
            Spacer(Modifier.width(8.dp))
        }
        if (s.active && !compact) Column(Modifier.width(130.dp), horizontalAlignment = Alignment.End) {
            DatePick(next, state.today, { state.moveSubscription(s, next, it) }, tr("Tahsil tarihi (sonrakiler de kayar)", "Charge date (later ones shift too)")) { open ->
                DateChip(next.short(), MaterialTheme.colorScheme.onSurface, onClick = open)
            }
            Text(if (days == 0) tr("bugün", "today") else tr("$days gün sonra", "in $days days"), style = MaterialTheme.typography.bodySmall,
                color = if (days <= 3) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.width(adaptive(150.dp, 108.dp)), horizontalAlignment = Alignment.End) {
            InlineMoney(s.amount, s.amount.fmtIn(s.currency), { v ->
                if (v != s.amount) state.saveSubscription(s.withPrice(v, state.today), tr("${s.name} tutarı ${v.fmtIn(s.currency)} oldu", "${s.name} amount is now ${v.fmtIn(s.currency)}"))
            }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = faded)
            val tl = state.toTry(s.monthlyAmount, s.currency)
            Hint(
                when {
                    tl == null -> tr("kur girilmedi", "no exchange rate")
                    s.currency == Currency.TRY && s.cycle == Cycle.MONTHLY -> tr("aylık", "monthly")
                    else -> tr("≈ ${tl.fmt()}/ay", "≈ ${tl.fmt()}/mo")
                },
                Modifier.padding(end = 6.dp),
            )
        }
    }
}

/**
 * Düzenlemede yenileme başlangıcı: tarih ve döngü değişmediyse eskisi aynen korunur (geçmiş tahsilat kontrolü ve
 * fiyat geçmişi kaymasın); yalnızca tarih değiştiyse dizi o güne kaydırılır; döngü değiştiyse yeni dizi seçilen günden başlar.
 */
internal fun renewalAnchorFor(existing: Subscription?, nextDate: LocalDate, cycle: Cycle, today: LocalDate): LocalDate = when {
    existing == null || cycle != existing.cycle -> nextDate
    nextDate == existing.nextRenewal(today) -> existing.renewalAnchor
    else -> existing.withNextRenewal(nextDate, today).renewalAnchor
}

@Composable
fun SubscriptionDialog(state: AppState, existing: Subscription?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var amount by remember { mutableStateOf(existing?.amount?.input() ?: "") }
    var currency by remember { mutableStateOf(existing?.currency ?: Currency.TRY) }
    var cycle by remember { mutableStateOf(existing?.cycle ?: Cycle.MONTHLY) }
    var category by remember { mutableStateOf(existing?.category ?: SubscriptionCategory.OTHER) }
    var date by remember { mutableStateOf((existing?.nextRenewal(state.today) ?: state.today).input()) }
    var payment by remember { mutableStateOf(existing?.paymentMethod ?: "") }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    var trial by remember { mutableStateOf(existing?.trialEnd?.input() ?: "") }
    val parsedTrial = parseDateInput(trial)
    val parsedAmount = parseMoneyInput(amount)?.takeIf { !it.isZero }   // 0 TL kayıt anlamsız
    val parsedDate = parseDateInput(date)
    val valid = name.isNotBlank() && parsedAmount != null && parsedDate != null && (trial.isBlank() || parsedTrial != null)

    FormDialog(
        title = if (existing == null) tr("Yeni abonelik", "New subscription") else tr("Aboneliği düzenle", "Edit subscription"),
        icon = Ico.Repeat,
        onDismiss = onClose, confirmEnabled = valid,
        onConfirm = {
            val base = existing ?: Subscription(id = newId(), name = name, amount = parsedAmount!!, renewalAnchor = parsedDate!!)
            // Para birimi değişince eski fiyatlar karşılaştırılamaz (USD → TL "+%4150 zam" görünmesin): geçmiş sıfırlanır
            val priced = if (existing != null && currency != existing.currency) base.copy(amount = parsedAmount!!, priceHistory = emptyList())
                else base.withPrice(parsedAmount!!, state.today)
            val updated = priced.copy(
                name = name.trim(), currency = currency, cycle = cycle, category = category,
                renewalAnchor = renewalAnchorFor(existing, parsedDate!!, cycle, state.today), paymentMethod = payment.ifBlank { null }, active = active,
                trialEnd = parsedTrial,
            )
            state.saveSubscription(updated, if (existing == null) tr("${updated.name} eklendi", "${updated.name} added") else tr("${updated.name} kaydedildi", "${updated.name} saved"))
            onClose()
        },
    ) {
        FormField(tr("Ad", "Name"), name, { name = it }, Modifier.fillMaxWidth())
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            FormField(tr("Tutar", "Amount"), amount, { amount = it }, Modifier.cell(), error = amount.isNotEmpty() && parsedAmount == null,
                hint = existing?.let { tr("Değişirse fiyat geçmişine eklenir", "Changes are added to price history") })
            DateField(tr("Sonraki yenileme", "Next renewal"), date, { date = it }, state.today, Modifier.cell())
        }
        DateField(tr("Ücretsiz deneme bitişi (isteğe bağlı)", "Free trial ends (optional)"), trial, { trial = it }, state.today, Modifier.fillMaxWidth(), optional = true)
        ChipSelector(tr("Para birimi", "Currency"), Currency.payment, currency, { it.symbol }) { currency = it }
        ChipSelector(tr("Döngü", "Cycle"), Cycle.entries, cycle, { it.label }) { cycle = it }
        ChipSelector(tr("Kategori", "Category"), SubscriptionCategory.entries, category, { it.label }, icon = { it.icon }) { category = it }
        val cards = state.latest.map { "${it.bank.displayName} •${it.cardLast4}" }
        if (cards.isNotEmpty()) ChipSelector(tr("Ödeme yöntemi", "Payment method"), listOf("") + cards, payment.takeIf { it in cards } ?: "", { it.ifEmpty { tr("Belirtilmedi", "Not specified") } }) { payment = it }
        if (existing != null) {
            existing.priceHistory.takeIf { it.size > 1 }?.let { h ->
                Hint(tr("Fiyat geçmişi: ", "Price history: ") + h.joinToString("  →  ") { "${it.date.short()} ${it.amount.fmtIn(existing.currency)}" })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(active, { active = it }); Spacer(Modifier.width(8.dp)); Text(if (active) tr("Aktif", "Active") else tr("Duraklatıldı", "Paused"))
                Spacer(Modifier.weight(1f))
                ActionChip(Ico.Trash, tr("Sil", "Delete"), { state.deleteSubscription(existing); onClose() }, Semantic.danger)
            }
        }
    }
}

/** Abonelik listesinin sıralaması; durdurulmuş abonelikler her zaman en altta. */
private enum class SubSort(private val text: () -> String) {
    RENEWAL({ tr("Sıradaki yenileme", "Next renewal") }),
    COST_DESC({ tr("Aylık maliyet: yüksekten düşüğe", "Monthly cost: high to low") }),
    COST_ASC({ tr("Aylık maliyet: düşükten yükseğe", "Monthly cost: low to high") }),
    NAME({ tr("Ad (A–Z)", "Name (A–Z)") }),
    CATEGORY({ tr("Kategori", "Category") }),
    NEWEST({ tr("En son başlayan", "Most recently started") });

    val label get() = text()
}
