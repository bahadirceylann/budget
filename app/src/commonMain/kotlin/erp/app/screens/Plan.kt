package erp.app.screens

import androidx.compose.foundation.background
import erp.core.text.tr
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

@Composable
fun PlanScreen(state: AppState) {
    val thisMonth = BudgetPlanner.firstOfMonth(state.today)
    var month by remember { mutableStateOf(thisMonth) }
    val plan = remember(state.language, state.data, state.statementRevision, month) { state.monthPlan(month) }
    val monthEnd = plan.month.plus(DatePeriod(months = 1))
    val current = month == thisMonth
    val daysLeft = if (current) state.today.daysUntil(monthEnd).coerceAtLeast(1) else 0
    // Ekstreler ay sonunda kesildiği için içinde bulunulan ayın harcamaları çoğu zaman henüz yoktur
    val lastDataMonth = remember(state.language, state.statementRevision) {
        BudgetPlanner.uniqueTransactions(state.statements.toList()).maxOfOrNull { it.date }?.let(BudgetPlanner::firstOfMonth)
    }

    ScreenScaffold(erp.app.Screen.PLAN.title, plan.month.monthLabel() + if (current) tr(" · ay sonuna $daysLeft gün", " · $daysLeft days to month end") else "", actions = {
        IconAction(Ico.ChevronLeft, tr("Önceki ay", "Previous month"), { month = month.plus(DatePeriod(months = -1)) })
        if (!current) ActionChip(Ico.Calendar, tr("Bu ay", "This month"), { month = thisMonth })
        IconAction(Ico.Chevron, tr("Sonraki ay", "Next month"), { month = month.plus(DatePeriod(months = 1)) })
        Spacer(Modifier.width(6.dp))
        ActionChip(Ico.Plus, tr("Gelir ekle", "Add income"), { state.dialog = Dialog.IncomeForm(null) }, Semantic.positive)
    }) {
        val compact = LocalCompact.current
        if (plan.missingRates.isNotEmpty()) {
            val codes = plan.missingRates.joinToString { it.symbol }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Semantic.warning.copy(alpha = 0.12f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ico.Alert, null, Modifier.size(18.dp), tint = Semantic.warning)
                Spacer(Modifier.width(10.dp))
                Text(tr("$codes kuru girilmediği için bu para birimindeki abonelikler bütçeye katılmadı; kalan tutar olduğundan yüksek görünebilir.",
                    "Subscriptions in $codes are left out because no exchange rate is set; the amount left may look higher than it is."),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                // Telefonda da kur girişine götürür (yalnızca simge, satıra sığsın)
                if (!compact) ActionChip(Ico.Repeat, tr("Kur gir", "Set rate"), { state.screen = erp.app.Screen.SUBSCRIPTIONS })
                else IconAction(Ico.Repeat, tr("Kur gir", "Set rate"), { state.screen = erp.app.Screen.SUBSCRIPTIONS }, Semantic.warning)
            }
            Spacer(Modifier.height(14.dp))
        }
        if (current && plan.spent.isZero && lastDataMonth != null && lastDataMonth < thisMonth) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ico.Clock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(tr("Bu ayın kart harcamaları henüz bir ekstreye yansımadı. Son harcamalar ${lastDataMonth.monthLabel()} ayında.", "This month's card spending is not on a statement yet. Latest spending is in ${lastDataMonth.monthLabel()}."),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (!compact) ActionChip(Ico.Chart, tr("${lastDataMonth.monthLabel()} bütçesine bak", "See ${lastDataMonth.monthLabel()} budget"), { month = lastDataMonth })
            }
            if (compact) Box(Modifier.padding(top = 8.dp)) { ActionChip(Ico.Chart, tr("${lastDataMonth.monthLabel()} bütçesine bak", "See ${lastDataMonth.monthLabel()} budget"), { month = lastDataMonth }) }
            Spacer(Modifier.height(14.dp))
        }
        // Özet: gelir − sabit − harcanan = kalan
        val t = rememberLoop(16000)
        HeroLayout(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).heroBackground(HeroGradient) { t.value }.padding(if (compact) 20.dp else 28.dp), 360.dp, compact,
            main = {
                Text(tr("Bu ay harcanabilir kalan", "Left to spend this month"), color = Color.White.copy(alpha = 0.8f))
                val left = plan.leftToSpend
                AnimatedMoney(left, fontSize = if (compact) 32.sp else 40.sp, fontWeight = FontWeight.Bold, color = if (left.isNegative) Color(0xFFFFB4A9) else Color.White)
                Text(
                    if (plan.income.isZero) tr("Gelir girilmedi: kalan, yalnızca giderlerin eksisi olarak görünür.", "No income entered: what is left shows only as minus expenses.")
                    else if (left.isNegative) tr("Gelir bu ayki giderleri karşılamıyor.", "Income doesn't cover this month's expenses.")
                    else if (current) tr("Günde yaklaşık ${Money(left.minor / daysLeft).fmt()} harcayabilirsiniz.", "You can spend about ${Money(left.minor / daysLeft).fmt()} a day.")
                    else tr("Ay ${left.fmt()} artıyla kapandı.", "The month closed ${left.fmt()} ahead."),
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium,
                )
            },
            side = {
                HeroLine(tr("Gelir", "Income"), plan.income, positive = true)
                HeroLine(tr("Abonelikler (aylık)", "Subscriptions (monthly)"), plan.subscriptions)
                HeroLine(tr("Faturalar", "Bills"), plan.bills)
                HeroLine(tr("Kart taksitleri", "Card installments"), plan.installments)
                if (!plan.goals.isZero) HeroLine(tr("Satın alma hedefleri", "Purchase goals"), plan.goals)
                HeroLine(tr("Diğer harcamalar", "Other spending"), plan.flexibleSpent)
            },
        )
        Spacer(Modifier.height(18.dp))

        ResponsiveRow(spacing = 18.dp) {
            // Gelirler
            Panel(Modifier.cell()) {
                SectionTitle(tr("Gelirler", "Income"), icon = Ico.Coins) { ActionChip(Ico.Plus, tr("Ekle", "Add"), { state.dialog = Dialog.IncomeForm(null) }, Semantic.positive) }
                if (state.data.incomes.isEmpty()) {
                    Hint(tr("Maaş, burs, harçlık gibi düzenli gelirlerinizi ekleyin. Kalan harcanabilir tutar bunlara göre hesaplanır.", "Add regular income like salary, scholarship or allowance. What is left to spend is calculated from it."))
                    Spacer(Modifier.height(10.dp))
                    QuickIncome(state)
                }
                state.data.incomes.forEach { inc ->
                    key(inc.id) {
                        HoverRow(Modifier.padding(vertical = 2.dp)) { hovered ->
                            IconTile(Ico.Coins, if (inc.active) Semantic.positive else MaterialTheme.colorScheme.outline, 34.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                InlineText(inc.name, { state.saveIncome(inc.copy(name = it)) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
                                Hint(tr("  her ayın ${inc.day}. günü", "  on day ${inc.day} of each month") + if (!inc.active) tr(" · durduruldu", " · paused") else "")
                            }
                            RowActions(hovered) {
                                IconAction(if (inc.active) Ico.Pause else Ico.Play, if (inc.active) tr("Durdur", "Pause") else tr("Devam ettir", "Resume"),
                                    { state.saveIncome(inc.copy(active = !inc.active), if (inc.active) "${inc.name} durduruldu" else tr("${inc.name} devam ediyor", "${inc.name} resumed")) })
                                IconAction(Ico.Edit, tr("Düzenle", "Edit"), { state.dialog = Dialog.IncomeForm(inc) })
                                IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteIncome(inc) }, Semantic.danger)
                            }
                            InlineMoney(inc.amount, inc.amount.fmt(), { state.saveIncome(inc.copy(amount = it)) },
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Semantic.positive)
                        }
                    }
                }
            }
            // Sabit giderler
            Panel(Modifier.cell()) {
                SectionTitle(tr("Sabit giderler", "Fixed costs"), icon = Ico.Layers)
                FixedLine(Ico.Repeat, tr("Abonelikler", "Subscriptions"), tr("${state.data.subscriptions.count { it.active }} aktif, aylık karşılığı", "${state.data.subscriptions.count { it.active }} active, monthly equivalent"), plan.subscriptions) { state.screen = Screen.SUBSCRIPTIONS }
                FixedLine(Ico.Receipt, tr("Faturalar", "Bills"), tr("bu ay girilenler + girilmeyenler için son 3 ay ortalaması", "entered this month + 3-month average for the rest"), plan.bills) { state.screen = Screen.BILLS }
                FixedLine(Ico.Layers, tr("Kart taksitleri", "Card installments"), tr("son ekstrelerdeki bu ayın taksitleri", "this month's installments on the latest statements"), plan.installments) { state.screen = Screen.INSTALLMENTS }
                FixedLine(Ico.Target, tr("Satın alma hedefleri", "Purchase goals"), tr("${state.data.goals.count { it.isOpen }} hedef · birikim payı + planlanan taksitler", "${state.data.goals.count { it.isOpen }} goals · savings + planned installments"), plan.goals) { state.screen = Screen.GOALS }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                KeyValue(tr("Toplam sabit gider ve hedefler", "Total fixed costs and goals"), (plan.fixed + plan.goals).fmt(), bold = true)
                if (!plan.income.isZero) {
                    Spacer(Modifier.height(6.dp))
                    val share = ((plan.fixed + plan.goals).minor.toFloat() / plan.income.minor).coerceIn(0f, 1f)
                    Meter(share, color = if (share > 0.6f) Semantic.warning else MaterialTheme.colorScheme.primary)
                    Hint(tr("Gelirin %${erp.core.text.TrText.possessive((share * 100).toInt())} sabit giderlere ve hedeflere gidiyor", "${(share * 100).toInt()}% of income goes to fixed costs and goals"))
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        // Kategori bütçeleri
        Panel(padding = 0.dp) {
            Row(Modifier.padding(20.dp, 18.dp, 20.dp, 6.dp)) {
                SectionTitle(tr("Kategori bütçeleri", "Category budgets"), icon = Ico.Wallet) {
                    if (!compact) Hint(tr("Limit sütununa tıklayıp aylık sınır yazın · harcama ${plan.month.monthLabel()}", "Tap the limit column to set a monthly limit · spending ${plan.month.monthLabel()}"))
                }
            }
            val all = SpendCategory.entries.filter { it != SpendCategory.FINANCE }
            var extra by remember { mutableStateOf(emptySet<SpendCategory>()) }
            val cats = all.filter { it in plan.limits || it in extra || !(plan.spentByCategory[it] ?: Money.ZERO).isZero }
                .sortedByDescending { (plan.spentByCategory[it] ?: Money.ZERO).minor + (if (it in plan.limits) 1_000_000_000L else 0) }
            if (cats.isEmpty()) Hint(tr("Bu ay harcama yok. Aşağıdan bir kategori seçip limit koyabilirsiniz.", "No spending this month. Pick a category below to set a limit."), Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            cats.forEach { c -> key(c) {
                val spent = plan.spentByCategory[c] ?: Money.ZERO
                val limit = plan.limits[c]
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (compact) CompactCategoryRow(state, c, spent, limit, plan.spentByCategory.values.maxOfOrNull { it.minor }?.coerceAtLeast(1) ?: 1)
                else HoverRow(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), onClick = null) { hovered ->
                    IconTile(c.icon, c.color, 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.width(170.dp)) {
                        Text(c.label, fontWeight = FontWeight.Medium)
                        if (limit != null && spent > limit) Text(tr("Limit ${(spent - limit).fmt()} aşıldı", "Over limit by ${(spent - limit).fmt()}"), color = Semantic.danger, style = MaterialTheme.typography.labelSmall)
                        else if (limit != null) Text(tr("${(limit - spent).fmt()} kaldı", "${(limit - spent).fmt()} left"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        if (limit != null && !limit.isZero) {
                            val f = spent.minor.toFloat() / limit.minor
                            Meter(f.coerceIn(0f, 1f), color = when { f > 1f -> Semantic.danger; f > 0.8f -> Semantic.warning; else -> c.color })
                        } else if (!spent.isZero) {
                            val max = plan.spentByCategory.values.maxOfOrNull { it.minor }?.coerceAtLeast(1) ?: 1
                            Meter(spent.minor.toFloat() / max, color = c.color.copy(alpha = 0.45f))
                        }
                    }
                    Text(spent.fmt(), fontWeight = FontWeight.SemiBold, modifier = Modifier.width(120.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    Text(" / ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.width(130.dp), contentAlignment = Alignment.CenterEnd) {
                        InlineEditor(
                            display = limit?.fmt() ?: tr("limit yok", "no limit"), editText = limit?.input() ?: "",
                            parse = { t -> if (t.isBlank()) Money.ZERO else parseMoneyInput(t) },
                            onCommit = { m -> state.setBudget(c, m.takeIf { !it.isZero }) },
                            color = if (limit == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                            align = androidx.compose.ui.text.style.TextAlign.End,
                        )
                    }
                    if (hovered && limit == null && !spent.isZero) {
                        IconAction(Ico.Sparkle, tr("Bu ayki harcamayı limit yap", "Use this month's spending as limit"), { state.setBudget(c, roundUp(spent)) })
                    } else Spacer(Modifier.width(34.dp))
                }
            }
            }
            val others = all.filter { it !in cats }
            if (others.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Hint(tr("Limit ekle:", "Add limit:"), Modifier.align(Alignment.CenterVertically))
                    others.forEach { c -> ActionChip(c.icon, c.label, { extra = extra + c }, c.color) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Hint(
            tr("Harcamalar yüklenen ekstrelerdeki bu ayın işlemlerinden hesaplanır; ekstre kesiminden sonraki harcamalar bir sonraki ekstrede görünür. ", "Spending is calculated from this month's transactions on imported statements; spending after the cut-off shows on the next statement. ") +
                tr("Fatura ve dijital abonelik kategorileri sabit giderlerde sayıldığı için kalan hesabında ikinci kez düşülmez.", "Bill and digital subscription categories count as fixed costs, so they are not subtracted twice."),
            Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Limit önerisi: harcamayı bir üst 100 TL'ye yuvarlar. */
private fun roundUp(m: Money) = Money(((m.minor + 9_999) / 10_000) * 10_000)

@Composable
private fun HeroLine(label: String, amount: Money, positive: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text((if (amount.isZero) "" else if (positive) "+" else "−") + amount.fmt(), color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun FixedLine(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, hint: String, amount: Money, onClick: () -> Unit) {
    HoverRow(Modifier.padding(vertical = 2.dp), onClick = onClick) { _ ->
        IconTile(icon, MaterialTheme.colorScheme.primary, 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            Hint(hint)
        }
        Text(amount.fmt(), fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Icon(Ico.Chevron, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "maaş 45000 15" gibi tek satırlık hızlı gelir girişi. */
@Composable
private fun QuickIncome(state: AppState) {
    var text by remember { mutableStateOf("") }
    fun submit() {
        val parts = text.trim().split(Regex("\\s+"))
        val day = parts.lastOrNull()?.toIntOrNull()?.takeIf { it in 1..31 && parts.size >= 3 }
        val amountPart = if (day != null) parts.dropLast(1) else parts
        val amount = amountPart.lastOrNull()?.let(::parseMoneyInput)?.takeIf { !it.isZero } ?: return
        val name = amountPart.dropLast(1).joinToString(" ").ifBlank { tr("Maaş", "Salary") }.replaceFirstChar { it.titlecase() }
        state.saveIncome(Income(newId(), name, amount, day ?: 1), tr("$name eklendi", "$name added"))
        text = ""
    }
    QuickField(text, { text = it }, tr("Hızlı ekle: \"maaş 45000 15\" (ad, tutar, gün)", "Quick add: \"salary 45000 15\" (name, amount, day)"), ::submit, leading = Ico.Plus)
}

@Composable
fun IncomeDialog(state: AppState, existing: Income?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: tr("Maaş", "Salary")) }
    var amount by remember { mutableStateOf(existing?.amount?.input() ?: "") }
    var day by remember { mutableStateOf(existing?.day?.toString() ?: "1") }
    val parsedAmount = parseMoneyInput(amount)?.takeIf { !it.isZero }   // 0 TL kayıt anlamsız
    val parsedDay = day.toIntOrNull()?.takeIf { it in 1..31 }
    FormDialog(
        if (existing == null) tr("Gelir ekle", "Add income") else tr("Geliri düzenle", "Edit income"), onClose,
        onConfirm = {
            val inc = (existing ?: Income(newId(), name, parsedAmount!!)).copy(name = name.trim(), amount = parsedAmount!!, day = parsedDay!!)
            state.saveIncome(inc, if (existing == null) tr("${inc.name} eklendi", "${inc.name} added") else null)
            onClose()
        },
        confirmEnabled = name.isNotBlank() && parsedAmount != null && parsedDay != null,
        icon = Ico.Coins,
    ) {
        FormField(tr("Ad", "Name"), name, { name = it }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormField(tr("Aylık tutar (TL)", "Monthly amount (TL)"), amount, { amount = it }, Modifier.weight(1f), error = amount.isNotEmpty() && parsedAmount == null)
            FormField(tr("Yattığı gün", "Pay day"), day, { day = it }, Modifier.weight(1f), error = parsedDay == null, hint = "1–31")
        }
        val total = state.data.incomes.filter { it.active && it.id != existing?.id }.map { it.amount }.sum() + (parsedAmount ?: Money.ZERO)
        Hint(tr("Toplam aylık gelir: ${total.fmt()}", "Total monthly income: ${total.fmt()}"))
    }
}

/** Telefonda kategori satırı: ad ve çubuk solda, harcanan / limit sağda alt alta. */
@Composable
private fun CompactCategoryRow(state: AppState, c: SpendCategory, spent: Money, limit: Money?, maxSpent: Long) {
    HoverRow(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), onClick = null) { hovered ->
        IconTile(c.icon, c.color, 30.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(c.label, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            if (limit != null && !limit.isZero) {
                val f = spent.minor.toFloat() / limit.minor
                Meter(f.coerceIn(0f, 1f), color = when { f > 1f -> Semantic.danger; f > 0.8f -> Semantic.warning; else -> c.color }, height = 6.dp)
            } else if (!spent.isZero) Meter(spent.minor.toFloat() / maxSpent, color = c.color.copy(alpha = 0.45f), height = 6.dp)
            if (limit != null && spent > limit) Text(tr("Limit ${(spent - limit).fmt()} aşıldı", "Over limit by ${(spent - limit).fmt()}"), color = Semantic.danger, style = MaterialTheme.typography.labelSmall)
            else if (limit != null) Text(tr("${(limit - spent).fmt()} kaldı", "${(limit - spent).fmt()} left"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(spent.fmt(), fontWeight = FontWeight.SemiBold)
            InlineEditor(
                display = limit?.let { "/ " + it.fmt() } ?: tr("limit yok", "no limit"), editText = limit?.input() ?: "",
                parse = { t -> if (t.isBlank()) Money.ZERO else parseMoneyInput(t) },
                onCommit = { m -> state.setBudget(c, m.takeIf { !it.isZero }) },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                align = androidx.compose.ui.text.style.TextAlign.End,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (limit == null && !spent.isZero) RowActions(hovered) { IconAction(Ico.Sparkle, tr("Bu ayki harcamayı limit yap", "Use this month's spending as limit"), { state.setBudget(c, roundUp(spent)) }) }
    }
}
