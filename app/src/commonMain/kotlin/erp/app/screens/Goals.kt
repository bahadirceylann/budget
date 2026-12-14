package erp.app.screens

import androidx.compose.animation.core.Animatable
import erp.core.text.tr
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppState
import erp.app.Dialog
import erp.app.Screen
import erp.app.ui.*
import erp.core.budget.*
import erp.core.model.Money
import erp.core.model.sum
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

private val INSTALLMENT_OPTIONS = listOf(1, 3, 6, 9, 12)

/** Satın alma hedefleri: büyük harcamalar için birikim ve taksit planı. */
@Composable
fun GoalsScreen(state: AppState) {
    val today = state.today
    val goals = GoalPlanner.sorted(state.data.goals, today)
    val open = goals.filter { it.isOpen }
    val closed = goals.filterNot { it.isOpen }
    val thisMonth = BudgetPlanner.firstOfMonth(today)
    val needThisMonth = GoalPlanner.forMonth(state.data.goals, thisMonth, today)
    val plan = remember(state.language, state.data, state.statementRevision) { state.monthPlan() }
    // Hedefler hesaba katılmadan önce kalan: hedeflerin bütçeye sığıp sığmadığını göstermek için
    val freeBeforeGoals = plan.leftToSpend + plan.goals

    ScreenScaffold(erp.app.Screen.GOALS.title, actions = {
        ActionChip(Ico.Wallet, tr("Aylık bütçede gör", "See in monthly budget"), { state.screen = Screen.PLAN })
        ActionChip(Ico.Plus, tr("Yeni hedef", "New goal"), { state.dialog = Dialog.GoalForm(null) }, filled = true)
    }) {
        // Özet
        val t = rememberLoop(16000)
        val compact = LocalCompact.current
        HeroLayout(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).heroBackground(HeroGradient) { t.value }.padding(if (compact) 20.dp else 28.dp), 340.dp, compact,
            main = {
                Text(tr("Bu ay hedeflere ayrılacak", "To set aside for goals this month"), color = Color.White.copy(alpha = 0.8f))
                AnimatedMoney(needThisMonth, fontSize = if (compact) 32.sp else 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    when {
                        open.isEmpty() -> tr("Henüz planlanan bir alım yok.", "No planned purchases yet.")
                        plan.income.isZero -> tr("Gelir girilmedi: bütçeye sığıp sığmadığı Aylık bütçe sayfasında gelir eklenince görünür.", "No income entered: whether it fits the budget shows once you add income on the Monthly Budget page.")
                        needThisMonth > freeBeforeGoals -> tr("Bu ay bütçede kalan ${freeBeforeGoals.fmt()}; hedefler bunu aşıyor. Tarihleri ileri almayı ya da taksiti düşünün.", "${freeBeforeGoals.fmt()} left in the budget this month; goals exceed it. Consider later dates or installments.")
                        else -> tr("Bütçede hedeflerden önce ${freeBeforeGoals.fmt()} kalıyor; hedeflerden sonra ${plan.leftToSpend.fmt()}.", "${freeBeforeGoals.fmt()} left before goals; ${plan.leftToSpend.fmt()} after goals.")
                    },
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium,
                )
            },
            side = {
                GoalHeroLine(tr("Planlanan alım", "Planned purchases"), "${open.size}")
                GoalHeroLine(tr("Toplam tutar", "Total amount"), open.map { it.price }.sum().fmt())
                GoalHeroLine(tr("Biriken", "Saved"), open.map { it.saved }.sum().fmt())
                GoalHeroLine(tr("Kalan", "Remaining"), open.map { it.remaining }.sum().fmt())
            },
        )
        Spacer(Modifier.height(16.dp))

        var quick by remember { mutableStateOf("") }
        QuickField(quick, { quick = it }, if (compact) tr("Hızlı ekle: \"Koltuk 45.000 haziran\"", "Quick add: \"Sofa 45,000 june\"") else tr("Hızlı ekle: \"Koltuk takımı 45.000 haziran\", \"Laptop 60000 6 ay\", \"Diş tedavisi 12.500\"", "Quick add: \"Sofa set 45,000 june\", \"Laptop 60000 6 months\", \"Dental work 12,500\""),
            leading = Ico.Plus, modifier = Modifier.fillMaxWidth(), onSubmit = {
                val parsed = GoalPlanner.parseQuick(quick, today)
                if (parsed == null) state.notify(tr("Ad ve tutar yazın, ör. \"Koltuk takımı 45.000 haziran\"", "Type a name and amount, e.g. \"Sofa set 45,000 june\""))
                else {
                    val (e, target) = parsed
                    state.saveGoal(
                        PurchaseGoal(newId(), e.name, e.amount, GoalPlanner.guessCategory(e.name), targetDate = target, createdAt = today),
                        tr("${e.name} plana eklendi", "${e.name} added to the plan") + (target?.let { tr(" · hedef ${it.monthLabel()}", " · target ${it.monthLabel()}") } ?: tr(" · tarih ya da aylık birikim girin", " · enter a date or monthly saving")),
                    )
                    quick = ""
                }
            })
        Spacer(Modifier.height(16.dp))

        if (open.isEmpty()) EmptyGoals(state)

        if (open.isNotEmpty()) {
            LoadChart(state)
            Spacer(Modifier.height(16.dp))
            open.chunked(if (compact) 1 else 2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    pair.forEach { g -> key(g.id) { GoalCard(state, g, Modifier.weight(1f)) } }
                    if (pair.size == 1 && !compact) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        if (closed.isNotEmpty()) {
            Panel(padding = 0.dp) {
                Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Alınanlar ve vazgeçilenler", "Bought and dropped"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    val bought = closed.filter { it.status == GoalStatus.BOUGHT }
                    if (bought.isNotEmpty()) Hint(tr("${bought.size} alım · toplam ${bought.map { it.paidAmount ?: it.price }.sum().fmt()}", "${bought.size} purchases · total ${bought.map { it.paidAmount ?: it.price }.sum().fmt()}"))
                }
                closed.forEach { g ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    key(g.id) { ClosedGoalRow(state, g) }
                }
            }
        }
    }
}

@Composable
private fun GoalHeroLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyGoals(state: AppState) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(GoalCategory.FURNITURE, GoalCategory.ELECTRONICS, GoalCategory.HEALTH, GoalCategory.TRAVEL).forEach { IconTile(it.icon, it.color, 48.dp) }
            }
            Spacer(Modifier.height(14.dp))
            Text(tr("Almak istediklerinizi planlayın", "Plan what you want to buy"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Hint(tr("Hedef tarih verirseniz her ay ne kadar ayırmanız gerektiğini, aylık tutar verirseniz ne zaman alabileceğinizi hesaplar. Taksitle alacaksanız taksitler ilgili aylarda bütçeye eklenir.", "Give a target date to see how much to set aside each month, or a monthly amount to see when you can buy it. If you'll pay in installments, they are added to the budget in those months."))
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tr("Koltuk takımı", "Sofa set"), tr("Bilgisayar", "Computer"), tr("Diş tedavisi", "Dental work"), tr("Tatil", "Holiday")).forEach { name ->
                    ActionChip(GoalPlanner.guessCategory(name).icon, name, { state.dialog = Dialog.GoalForm(null, name) }, GoalPlanner.guessCategory(name).color)
                }
            }
        }
    }
}

/** Önümüzdeki 12 ayda hedeflerin bütçeye yükü (birikim payı + taksitler). */
@Composable
private fun LoadChart(state: AppState) {
    val start = BudgetPlanner.firstOfMonth(state.today)
    val months = (0 until 12).map { start.plus(DatePeriod(months = it)) }
    val values = months.map { GoalPlanner.forMonth(state.data.goals, it, state.today) }
    val max = values.maxOf { it.minor }.coerceAtLeast(1)
    val compact = LocalCompact.current
    Panel {
        SectionTitle(tr("Önümüzdeki 12 ay", "Next 12 months"), icon = Ico.Chart) { if (!compact) Hint(tr("her ay hedeflere ayrılacak tutar ve planlanan taksitler", "amount set aside for goals each month and planned installments")) }
        if (values.all { it.isZero }) {
            Hint(tr("Hedeflere tarih ya da aylık birikim girdiğinizde 12 aylık yük dağılımı burada görünür.", "Enter a date or monthly saving for goals to see the 12-month breakdown here."))
            return@Panel
        }
        Row(Modifier.fillMaxWidth().height(130.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 10.dp), verticalAlignment = Alignment.Bottom) {
            months.zip(values).forEach { (m, v) ->
                val anim = remember { Animatable(0f) }
                LaunchedEffect(v) { anim.animateTo((v.minor.toFloat() / max).coerceIn(if (v.isZero) 0f else 0.04f, 1f), tween(700)) }
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    if (!v.isZero && !compact) Text(v.fmt(false), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                    Box(Modifier.fillMaxWidth(if (compact) 0.78f else 1f).weight(1f, fill = false).fillMaxHeight(anim.value).clip(RoundedCornerShape(6.dp))
                        .background(if (m == start) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)))
                    Spacer(Modifier.height(3.dp))
                    Text(
                        erp.core.text.monthsShort[m.month.ordinal],   // "Dec 1" değil, yalnız ay adı (her dilde)
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = if (compact) 10.sp else 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun GoalCard(state: AppState, g: PurchaseGoal, modifier: Modifier) {
    val today = state.today
    val need = GoalPlanner.monthlyNeed(g, today)
    val eta = GoalPlanner.eta(g, today)
    val compact = LocalCompact.current
    Panel(modifier, padding = if (compact) 16.dp else 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(g.category.icon, g.category.color, 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                InlineText(g.name, { state.saveGoal(g.copy(name = it)) }, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), width = 260.dp)
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Hint("  ${g.category.label} · ")
                    val pColor = when (g.priority) { GoalPriority.HIGH -> Semantic.danger; GoalPriority.NORMAL -> MaterialTheme.colorScheme.primary; GoalPriority.LOW -> MaterialTheme.colorScheme.onSurfaceVariant }
                    Text(g.priority.label, style = MaterialTheme.typography.labelMedium, color = pColor, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(pColor.copy(alpha = 0.10f))
                            .clickable { state.saveGoal(g.copy(priority = GoalPriority.entries[(g.priority.ordinal + 1) % GoalPriority.entries.size])) }
                            .padding(horizontal = 8.dp, vertical = 2.dp))
                    if (GoalPlanner.behind(g, today)) { Spacer(Modifier.width(6.dp)); Pill(tr("Aylık tutar yetişmiyor", "Monthly amount falls short"), Semantic.warning, Ico.Alert) }
                    if (g.targetDate?.let { it < today } == true && !g.remaining.isZero && !g.usesInstallments) { Spacer(Modifier.width(6.dp)); Pill(tr("Tarih geçti", "Date passed"), Semantic.danger, Ico.Clock) }
                }
            }
            IconAction(Ico.Edit, tr("Tüm ayrıntılar", "All details"), { state.dialog = Dialog.GoalForm(g) })
            IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteGoal(g) }, Semantic.danger)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                Donut(listOf(g.progress to g.category.color), Modifier.size(if (compact) 68.dp else 96.dp), stroke = if (compact) 8.dp else 10.dp)
                Text(erp.core.text.percentText("${(g.progress * 100).toInt()}"), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(if (compact) 12.dp else 18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Fiyat", "Price"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    InlineMoney(g.price, g.price.fmt(), { state.saveGoal(g.copy(price = it), tr("${g.name}: fiyat ${it.fmt()}", "${g.name}: price ${it.fmt()}")) },
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Biriken", "Saved"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(g.saved.fmt(), fontWeight = FontWeight.SemiBold, color = if (g.saved.isZero) MaterialTheme.colorScheme.onSurfaceVariant else Semantic.positive, modifier = Modifier.padding(end = 6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Hedef", "Target"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DatePick(g.targetDate ?: today.plus(DatePeriod(months = 3)), today, { state.saveGoal(g.copy(targetDate = it), tr("${g.name}: hedef ${it.monthLabel()}", "${g.name}: target ${it.monthLabel()}")) }, tr("Hedef tarih", "Target date")) { open ->
                        DateChip(g.targetDate?.let { it.short() + " " + it.year } ?: tr("tarih seç", "pick date"),
                            if (g.targetDate == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, onClick = open)
                    }
                    if (g.targetDate != null) IconAction(Ico.Close, tr("Tarihi kaldır (aylık birikime göre planla)", "Remove date (plan by monthly saving)"), { state.saveGoal(g.copy(targetDate = null)) }, size = 26.dp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (compact) tr("Aylık", "Monthly") else tr("Ayda ayırabileceğim", "I can set aside monthly"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    InlineEditor(g.monthlySaving?.fmt() ?: tr("yaz", "enter"), g.monthlySaving?.input() ?: "", { s -> if (s.isBlank()) Money.ZERO else parseMoneyInput(s) },
                        { m -> state.saveGoal(g.copy(monthlySaving = m.takeIf { !it.isZero })) },
                        color = if (g.monthlySaving == null) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Meter(g.progress, color = g.category.color)
        Spacer(Modifier.height(10.dp))

        // Plan özeti
        val summary = when {
            g.remaining.isZero -> tr("Tutar birikti. Aldığınızda \"Aldım\" deyin.", "Amount saved. Tap \"Bought\" when you buy it.")
            g.usesInstallments -> tr("${g.installments} taksit: ayda ${g.installmentAmount!!.fmt()}", "${g.installments} installments: ${g.installmentAmount!!.fmt()} a month") +
                (g.targetDate?.let { " · ${it.monthLabel()}–${it.plus(DatePeriod(months = g.installments - 1)).monthLabel()}" } ?: tr(" · alındığı aydan başlar", " · starts the month you buy")) +
                if (!g.saved.isZero) tr(" (biriken ${g.saved.fmt()} peşinat)", " (saved ${g.saved.fmt()} as down payment)") else ""
            g.targetDate != null && need != null && g.targetDate!! < today -> tr("Hedef tarih geçti; kalan ${g.remaining.fmt()}", "Target date passed; ${g.remaining.fmt()} left")
            g.targetDate != null && need != null -> tr("${g.targetDate!!.monthLabel()} için her ay ${need.fmt()} ayırmalısınız", "Set aside ${need.fmt()} a month for ${g.targetDate!!.monthLabel()}") +
                (g.monthlySaving?.let { if (GoalPlanner.behind(g, today)) tr(" — ayda ${it.fmt()} ile yetişmez", " — ${it.fmt()} a month is not enough") else "" } ?: "")
            eta != null -> tr("Ayda ${g.monthlySaving!!.fmt()} ile ${eta.monthLabel()} ayında alınabilir", "With ${g.monthlySaving!!.fmt()} a month, you can buy it in ${eta.monthLabel()}")
            else -> tr("Hedef tarih ya da ayda ayırabileceğiniz tutarı girin.", "Enter a target date or how much you can set aside monthly.")
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (g.usesInstallments) Ico.Layers else Ico.Target, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint(tr("Ödeme: ", "Payment: "))
            INSTALLMENT_OPTIONS.forEach { n ->
                val sel = g.installments == n
                Text(if (n == 1) tr("Peşin", "Upfront") else tr("$n taksit", "$n installments"), style = MaterialTheme.typography.labelMedium,
                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(end = 4.dp).clip(RoundedCornerShape(50))
                        .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { if (!sel) state.saveGoal(g.copy(installments = n)) }
                        .padding(horizontal = 9.dp, vertical = 4.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Para ayırma: tıklayınca tutar yazılır, Enter ile kaydedilir (eksi tutar geri alır)
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Semantic.positive.copy(alpha = 0.12f)).padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ico.Coins, null, Modifier.size(15.dp), tint = Semantic.positive)
                InlineEditor(tr("Para ayır", "Set aside"), need?.takeIf { !it.isZero }?.input() ?: "", ::parseSignedMoneyInput, { state.depositToGoal(g, it) },
                    style = MaterialTheme.typography.labelLarge, color = Semantic.positive)
            }
            need?.takeIf { !it.isZero && !g.usesInstallments }?.let { n ->
                ActionChip(Ico.Plus, tr("Bu ayın payı ${n.fmt()}", "This month's share ${n.fmt()}"), { state.depositToGoal(g, n) }, Semantic.positive)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconAction(Ico.Close, tr("Vazgeç (alınmayacak)", "Drop (won\'t buy)"), { state.dropGoal(g) })
                Spacer(Modifier.width(8.dp))
                ActionChip(Ico.Check, tr("Aldım", "Bought"), { state.markGoalBought(g) }, Semantic.positive, filled = true)
            }
        }
        if (g.note.isNotBlank()) { Spacer(Modifier.height(8.dp)); Hint(g.note) }
    }
}

@Composable
private fun ClosedGoalRow(state: AppState, g: PurchaseGoal) {
    HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { hovered ->
        IconTile(g.category.icon, if (g.status == GoalStatus.BOUGHT) g.category.color else MaterialTheme.colorScheme.outline, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(g.name, fontWeight = FontWeight.Medium, textDecoration = if (g.status == GoalStatus.DROPPED) TextDecoration.LineThrough else null)
            val diff = g.paidAmount?.let { it - g.price }
            Hint(
                "  ${g.status.label}" + (g.doneDate?.let { " · ${it.long()}" } ?: "") +
                    (if (diff != null && !diff.isZero) tr(" · plandan ${diff.abs().fmt()} ${if (diff.isNegative) "ucuz" else "pahalı"}", " · ${diff.abs().fmt()} ${if (diff.isNegative) "cheaper" else "more"} than planned") else "") +
                    (if (!g.saved.isZero) tr(" · biriken ${g.saved.fmt()}", " · saved ${g.saved.fmt()}") else ""),
            )
        }
        RowActions(hovered) {
            IconAction(Ico.Undo, tr("Yeniden plana al", "Back to plan"), { state.reopenGoal(g) })
            IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteGoal(g) }, Semantic.danger)
            Spacer(Modifier.width(6.dp))
        }
        if (g.status == GoalStatus.BOUGHT) InlineMoney(g.paidAmount ?: g.price, (g.paidAmount ?: g.price).fmt(),
            { state.saveGoal(g.copy(paidAmount = it)) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
        else Text(g.price.fmt(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp))
    }
}

@Composable
fun GoalDialog(state: AppState, existing: PurchaseGoal?, preset: String, onClose: () -> Unit) {
    val today = state.today
    var name by remember { mutableStateOf(existing?.name ?: preset) }
    var price by remember { mutableStateOf(existing?.price?.input() ?: "") }
    var category by remember { mutableStateOf(existing?.category ?: GoalPlanner.guessCategory(preset)) }
    var categoryTouched by remember { mutableStateOf(existing != null) }
    var target by remember { mutableStateOf(existing?.targetDate?.input() ?: "") }
    var monthly by remember { mutableStateOf(existing?.monthlySaving?.input() ?: "") }
    var installments by remember { mutableStateOf(existing?.installments ?: 1) }
    var priority by remember { mutableStateOf(existing?.priority ?: GoalPriority.NORMAL) }
    var saved by remember { mutableStateOf(if (existing == null) "" else "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }

    val parsedPrice = parseMoneyInput(price)
    val parsedTarget = if (target.isBlank()) null else parseDateInput(target)
    val parsedMonthly = if (monthly.isBlank()) null else parseMoneyInput(monthly)
    val parsedSaved = if (saved.isBlank()) null else parseMoneyInput(saved)
    val valid = name.isNotBlank() && parsedPrice != null && !parsedPrice.isZero && (target.isBlank() || parsedTarget != null) &&
        (monthly.isBlank() || parsedMonthly != null) && (saved.isBlank() || parsedSaved != null)

    FormDialog(if (existing == null) tr("Yeni satın alma hedefi", "New purchase goal") else tr("Hedefi düzenle", "Edit goal"), onClose, icon = category.icon, confirmEnabled = valid, onConfirm = {
        val base = existing ?: PurchaseGoal(newId(), name.trim(), parsedPrice!!, createdAt = today)
        val g = base.copy(
            name = name.trim(), price = parsedPrice!!, category = category, targetDate = parsedTarget, monthlySaving = parsedMonthly,
            installments = installments, priority = priority, note = note.trim(),
            deposits = base.deposits + listOfNotNull(parsedSaved?.takeIf { !it.isZero }?.let { GoalDeposit(today, it) }),
        )
        state.saveGoal(g, if (existing == null) tr("${g.name} plana eklendi", "${g.name} added to the plan") else "${g.name} kaydedildi")
        onClose()
    }) {
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            FormField(tr("Ne alacaksınız?", "What will you buy?"), name, { name = it; if (!categoryTouched) category = GoalPlanner.guessCategory(it) }, Modifier.cell(2f))
            FormField(tr("Fiyat (TL)", "Price (TL)"), price, { price = it }, Modifier.cell(1f), error = price.isNotEmpty() && parsedPrice == null)
        }
        ChipSelector(tr("Kategori", "Category"), GoalCategory.entries, category, { it.label }, icon = { it.icon }) { category = it; categoryTouched = true }
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            DateField(tr("Hedef tarih", "Target date"), target, { target = it }, today, Modifier.cell(), optional = true)
            FormField(tr("Aylık ayırabileceğim", "I can set aside monthly"), monthly, { monthly = it }, Modifier.cell(), error = monthly.isNotBlank() && parsedMonthly == null, hint = tr("Tarih yoksa ne zaman alınacağını bulur", "Without a date, finds when you can buy it"))
        }
        ChipSelector(tr("Nasıl ödenecek?", "How will you pay?"), INSTALLMENT_OPTIONS, installments, { if (it == 1) tr("Peşin", "Upfront") else tr("$it taksit", "$it installments") }) { installments = it }
        // Canlı hesap
        if (parsedPrice != null) {
            val preview = PurchaseGoal("p", name, parsedPrice, category, parsedTarget, priority, installments, parsedMonthly,
                (existing?.deposits.orEmpty()) + listOfNotNull(parsedSaved?.let { GoalDeposit(today, it) }), createdAt = today)
            val text = when {
                preview.usesInstallments -> tr("Ayda ${preview.installmentAmount!!.fmt()} taksit, ${installments} ay", "${preview.installmentAmount!!.fmt()} a month for ${installments} months") + (parsedTarget?.let { tr(", ${it.monthLabel()} ayından başlar", ", starting ${it.monthLabel()}") } ?: "")
                parsedTarget != null -> tr("Her ay ${GoalPlanner.monthlyNeed(preview, today)!!.fmt()} ayırmanız gerekir (${GoalPlanner.monthsBetween(today, parsedTarget)} ay)", "You need to set aside ${GoalPlanner.monthlyNeed(preview, today)!!.fmt()} a month (${GoalPlanner.monthsBetween(today, parsedTarget)} months)")
                parsedMonthly != null && !parsedMonthly.isZero -> tr("Ayda ${parsedMonthly.fmt()} ile ${GoalPlanner.eta(preview, today)!!.monthLabel()} ayında alınabilir", "With ${parsedMonthly.fmt()} a month, you can buy it in ${GoalPlanner.eta(preview, today)!!.monthLabel()}")
                else -> tr("Tarih ya da aylık tutar girerseniz plan hesaplanır.", "Enter a date or monthly amount to calculate the plan.")
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        ChipSelector(tr("Öncelik", "Priority"), GoalPriority.entries, priority, { it.label }) { priority = it }
        ResponsiveRow(spacing = 8.dp, compactSpacing = 8.dp) {
            FormField(if (existing == null) tr("Biriken (varsa)", "Saved (if any)") else tr("Birikime ekle", "Add to savings"), saved, { saved = it }, Modifier.cell(1f),
                error = saved.isNotBlank() && parsedSaved == null)
            FormField(tr("Not (model, mağaza…)", "Note (model, store…)"), note, { note = it }, Modifier.cell(2f))
        }
        if (existing != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip(Ico.Trash, tr("Hedefi sil", "Delete goal"), { state.deleteGoal(existing); onClose() }, Semantic.danger)
        }
    }
}
