package erp.app.screens

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.ui.*
import erp.core.budget.ShoppingItem
import erp.core.budget.SpendCategory
import erp.core.model.Money
import erp.core.model.sum
import erp.core.text.tr

/**
 * Market alışveriş listesi: hızlı ekleme, sık alınanlar, tahmini toplam ve market bütçesiyle karşılaştırma.
 * Alışveriş bitince toplam isteğe bağlı olarak nakit harcaması (Market) kaydedilir.
 */
@Composable
fun ShoppingScreen(state: AppState) {
    val items = state.data.shopping
    val open = items.filterNot { it.done }
    val done = items.filter { it.done }
    var finishing by remember { mutableStateOf(false) }

    ScreenScaffold(erp.app.Screen.SHOPPING.title,
        if (items.isEmpty()) null else tr("${open.size} alınacak · ${done.size} alındı", "${open.size} to buy · ${done.size} bought"),
        actions = {
            if (done.isNotEmpty()) ActionChip(Ico.Check, tr("Alışverişi bitir", "Finish shopping"), { finishing = true }, filled = true)
        }) {
        var quick by remember { mutableStateOf("") }
        QuickField(quick, { quick = it }, tr("Ekle: \"süt 2 lt 45\", \"ekmek\", \"deterjan 180\"", "Add: \"milk 2 l 45\", \"bread\", \"detergent 180\""),
            leading = Ico.Plus, modifier = Modifier.fillMaxWidth(), onSubmit = { state.addShopping(quick); quick = "" })
        // Yazılanın nasıl anlaşıldığı: sondaki sayı miktar mı fiyat mı, eklemeden görülsün
        erp.app.parseShopping(quick)?.takeIf { it.second.isNotEmpty() || it.third != null }?.let { (n, q, p) ->
            Hint(listOfNotNull(n, q.ifEmpty { null }?.let { tr("miktar $it", "qty $it") }, p?.let { tr("fiyat ${it.fmt()}", "price ${it.fmt()}") }).joinToString(" · ") +
                tr("  (fiyat için \"TL\" yazın)", "  (add \"TL\" for a price)").takeIf { p == null } .orEmpty(),
                Modifier.padding(start = 12.dp, top = 4.dp))
        }
        Spacer(Modifier.height(10.dp))

        // Sık alınanlar: listede olmayanlar, en çok eklenenden başlayarak
        val inList = items.map { it.name.lowercase() }.toSet()
        val frequent = state.data.shoppingHistory.filter { (k, n) -> n >= 2 && k !in inList }.entries.sortedByDescending { it.value }.take(12)
        if (frequent.isNotEmpty()) {
            Hint(tr("Sık alınanlar", "Frequently bought"))
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                frequent.forEach { (name, _) ->
                    AssistChip({ state.addShopping(name) }, label = { Text(name.replaceFirstChar { it.uppercase() }) },
                        leadingIcon = { Icon(Ico.Plus, null, Modifier.size(14.dp)) })
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Tahmini toplam ve market bütçesi
        val estimate = open.mapNotNull { it.price }.sum()
        val plan = remember(state.language, state.data, state.statementRevision) { state.monthPlan() }
        val limit = plan.limits[SpendCategory.MARKET]
        val spent = plan.spentByCategory[SpendCategory.MARKET] ?: Money.ZERO
        if (open.any { it.price != null } || limit != null) {
            ResponsiveRow(compactColumns = 2) {
                Kpi(tr("Tahmini tutar", "Estimated total"), estimate, Modifier.cell(), icon = Ico.Cart,
                    hint = tr("${open.count { it.price != null }}/${open.size} ürünün fiyatı girili", "${open.count { it.price != null }}/${open.size} items priced"))
                if (limit != null) {
                    val left = limit - spent
                    Kpi(tr("Market bütçesinde kalan", "Left in grocery budget"), left, Modifier.cell(), icon = Ico.Wallet,
                        accent = if (left < estimate) Semantic.danger else Semantic.positive,
                        valueColor = if (left.isNegative) Semantic.danger else Color.Unspecified,
                        hint = if (left < estimate) tr("liste bütçeyi aşıyor", "the list exceeds the budget") else tr("aylık sınır ${limit.fmt()}", "monthly limit ${limit.fmt()}"))
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (items.isEmpty()) {
            Panel {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    IconTile(Ico.Cart, MaterialTheme.colorScheme.primary, 48.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(tr("Liste boş", "The list is empty"), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(tr("Yukarıdan ürün ekleyin. Sona fiyat yazarsanız (\"peynir 220\") tahmini toplam hesaplanır.",
                        "Add items above. Put a price at the end (\"cheese 220\") to see an estimated total."),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        } else Panel(padding = 0.dp) {
            (open + done).forEachIndexed { i, item ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // Satır kimliğe bağlı: işaretlenen ürün listede yer değiştirince açık fiyat kutusu başka ürüne geçmesin
                key(item.id) { ShoppingRow(state, item) }
            }
        }
    }

    if (finishing) FinishShoppingDialog(state, done) { finishing = false }
}

@Composable
private fun ShoppingRow(state: AppState, item: ShoppingItem) {
    var editingPrice by remember { mutableStateOf(false) }
    HoverRow(Modifier.padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp), onClick = { state.toggleShopping(item) }) { hovered ->
        Checkbox(item.done, { state.toggleShopping(item) })
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (item.quantity.isNotBlank()) Text(item.quantity, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (editingPrice) {
            var text by remember { mutableStateOf(item.price?.input() ?: "") }
            var hadFocus by remember { mutableStateOf(false) }
            // Boş metin fiyatı siler; geçersiz metin eski fiyatı silmez. Esc ya da dışarı dokunmak vazgeçer.
            QuickField(text, { text = it }, "TL", modifier = Modifier.width(110.dp)
                .onFocusChanged { f -> if (f.isFocused) hadFocus = true else if (hadFocus) editingPrice = false }
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { editingPrice = false; true } else false },
                onSubmit = {
                    val price = if (text.isBlank()) null else parseMoneyInput(text)
                    if (text.isBlank() || price != null) { state.saveShopping(item.copy(price = price)); editingPrice = false }
                })
        } else Text(
            item.price?.fmt() ?: tr("fiyat ekle", "add price"),
            style = if (item.price == null) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
            color = if (item.price == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (item.price == null) FontWeight.Normal else FontWeight.Medium,
            modifier = Modifier.clickable { editingPrice = true }.padding(horizontal = 6.dp, vertical = 8.dp),
        )
        IconAction(Ico.Close, tr("Listeden çıkar", "Remove"), { state.removeShopping(item) })
    }
}

@Composable
private fun FinishShoppingDialog(state: AppState, done: List<ShoppingItem>, onClose: () -> Unit) {
    val estimate = done.mapNotNull { it.price }.sum()
    var amount by remember { mutableStateOf(if (estimate.isZero) "" else estimate.input()) }
    var asCash by remember { mutableStateOf(true) }
    val m = parseMoneyInput(amount)
    FormDialog(
        tr("Alışverişi bitir", "Finish shopping"), onClose,
        onConfirm = { state.finishShopping(if (asCash) m else null); onClose() },
        confirmEnabled = !asCash || (m != null && !m.isZero), confirmText = tr("Bitir", "Finish"), icon = Ico.Cart,
    ) {
        Text(tr("${done.size} ürün alındı; listeden kaldırılacak.", "${done.size} items bought; they'll be removed from the list."))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { asCash = !asCash }) {
            Checkbox(asCash, { asCash = it })
            Text(tr("Nakit ödedim: tutarı cüzdandan düş (Market harcaması)", "Paid in cash: take it from the wallet (Groceries)"))
        }
        if (asCash) FormField(tr("Ödenen tutar (TL)", "Amount paid (TL)"), amount, { amount = it }, Modifier.fillMaxWidth(), error = amount.isNotEmpty() && m == null)
        else Hint(tr("Kartla ödediyseniz harcama ekstreden ya da ekran görüntüsünden gelir; burada kaydetmeye gerek yok.",
            "If you paid by card, the spending comes from the statement or a screenshot; no need to record it here."))
    }
}
