package erp.app.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.Screen
import erp.app.ui.*
import erp.core.budget.cardKey
import erp.core.model.Bank
import erp.core.parse.LiveImport
import erp.core.parse.ScreenshotResult
import erp.core.text.tr

/**
 * Banka uygulamasının hareket ekranı görüntülerinden ya da bankanın dönem içi işlem dökümünden (ör. Garanti
 * "Dönemiçi İşlemler" PDF'i) okunan işlemlerin önizlemesi.
 * Görüntüler tanınan bankaya göre ayrı bölümlere ayrılır; her bölüm için kart ayrı seçilir.
 * Son ekstreden sonraki ve daha önce eklenmemiş hareketler işaretli gelir.
 */
@Composable
fun ScreenshotImportDialog(state: AppState, results: List<ScreenshotResult>, fromFile: Boolean, onClose: () -> Unit) {
    val groups = remember(results) { LiveImport.groupByBank(results).filter { it.transactions.isNotEmpty() } }

    // Kart seçenekleri: bilinen kredi kartları + tanınan ama henüz kartı olmayan bankalar
    val known = remember(state.language, state.statementRevision) { state.latestAll.map { it.cardKey() }.distinct() }
    // Kart seçeneği hiç yoksa (ilk kullanım, banka tanınmadı) seçilebilecek genel bir kart sun: "Ekle" sonsuza dek kapalı kalmasın
    val options = (known + groups.mapNotNull { g -> g.bank?.let { b -> newCardKey(b, g.cardLast4).takeIf { known.none { k -> k.startsWith("${b.name}-") } } } }).distinct()
        .ifEmpty { listOf(newCardKey(Bank.OTHER, groups.firstNotNullOfOrNull { it.cardLast4 })) }
    val cards = remember(groups) { mutableStateListOf<String?>().apply { groups.forEach { add(guessCard(it.bank, it.cardLast4, known, options)) } } }

    val plans = groups.indices.map { gi ->
        val card = cards[gi]
        remember(state.language, gi, card, state.statementRevision) {
            card?.let { k ->
                val last = state.lastStatement(k)
                LiveImport.plan(groups[gi].transactions, last?.statementDate, state.liveStatement(k)?.transactions.orEmpty(), last?.transactions)
            }
                ?: groups[gi].transactions.map { LiveImport.Candidate(it, LiveImport.Status.NEW) }
        }
    }
    // Seçili hareketler: (bölüm, satır). Her bölümün seçimi kendi planına bağlı: bir bölümün kartı değişince
    // yalnızca o bölümün işaretleri yenilenir, diğer bölümlerde kullanıcının yaptığı seçim korunur
    val perGroup = groups.indices.map { gi ->
        remember(plans[gi]) { mutableStateOf(plans[gi].indices.filter { plans[gi][it].status == LiveImport.Status.NEW }.toSet()) }
    }
    val checked = perGroup.flatMapIndexed { gi, sel -> sel.value.map { gi to it } }.toSet()
    val setChecked: (Set<Pair<Int, Int>>) -> Unit = { next ->
        perGroup.forEachIndexed { gi, sel -> sel.value = next.filter { it.first == gi }.map { it.second }.toSet() }
    }
    val ready = groups.indices.filter { gi -> cards[gi] != null && checked.any { it.first == gi } }
    val missingCard = groups.indices.any { gi -> cards[gi] == null && checked.any { it.first == gi } }

    FormDialog(
        if (fromFile) tr("Güncel hareketleri ekle", "Add recent transactions") else tr("Ekran görüntüsünden ekle", "Add from screenshot"), onClose,
        onConfirm = {
            // Aynı karta giden bölümler birleştirilir; görüntüler arasında tekrar eden hareketler bir kez eklenir
            val byCard = ready.groupBy { cards[it]!! }.mapValues { (_, gis) ->
                LiveImport.combine(gis.map { gi -> checked.filter { it.first == gi }.map { it.second }.sorted().map { plans[gi][it].tx } })
            }
            state.addLiveTransactions(byCard)
            state.cardFilters = byCard.keys.mapNotNull { k -> state.liveStatement(k)?.cardKey() }.toSet()
            state.periodFilters = emptySet()
            state.screen = Screen.TRANSACTIONS
            onClose()
        },
        confirmEnabled = ready.isNotEmpty() && !missingCard,
        confirmText = tr("${checked.count { it.first in ready }} hareketi ekle", "Add ${checked.count { it.first in ready }}"),
        icon = Ico.Image,
    ) {
        if (groups.isEmpty()) {
            Text(tr("Görüntüde hareket bulunamadı.", "No transactions found in the image."), fontWeight = FontWeight.Medium)
            Hint(tr("Bankanızın uygulamasında kart ya da hesap hareketleri listesinin ekran görüntüsünü seçin. Tarihler ve tutarlar görünür olmalı.",
                "Choose a screenshot of the card or account transaction list in your bank's app. Dates and amounts must be visible."))
            return@FormDialog
        }
        if (groups.size > 1) Hint(tr("Farklı bankaların görüntüleri ayrı bölümlerde. Her bölümün kartını kontrol edin; yanlışsa doğrusunu seçin.",
            "Screenshots from different banks are in separate sections. Check each section's card and pick the right one if needed."))
        groups.forEachIndexed { gi, g ->
            if (gi > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            GroupSection(state, g, gi, groups.size, options, cards[gi], { cards[gi] = it }, plans[gi], checked, setChecked)
        }
        if (missingCard) Text(tr("Kartı seçilmemiş bölüm var: kart seçin ya da o bölümdeki işaretleri kaldırın.",
            "A section has no card: choose one or untick its rows."), color = Semantic.warning, style = MaterialTheme.typography.bodySmall)
        Hint(tr("Bu hareketler kartın gerçek ekstresi yüklenince otomatik olarak ekstredekilerle değiştirilir; borca eklenmez, bütçe ve istatistikte görünür.",
            "When the card's statement is imported these are replaced by the statement automatically; they are not added to debt but show in budget and statistics."))
    }
}

@Composable
private fun GroupSection(
    state: AppState, g: LiveImport.ImageGroup, gi: Int, groupCount: Int, options: List<String>,
    card: String?, onCard: (String) -> Unit, plan: List<LiveImport.Candidate>,
    checked: Set<Pair<Int, Int>>, onChecked: (Set<Pair<Int, Int>>) -> Unit,
) {
    val images = g.images.joinToString(", ") { (it + 1).toString() }
    if (groupCount > 1 || g.bank == null) Text(
        (if (g.images.size == 1) tr("Görüntü $images", "Image $images") else tr("Görüntüler $images", "Images $images")) + " · " +
            (g.bank?.let { tr("${it.displayName} olarak tanındı", "recognised as ${it.displayName}") } ?: tr("banka tanınamadı", "bank not recognised")),
        fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall,
    )
    ChipSelector(tr("Hangi kart?", "Which card?"), options, card ?: "", { state.cardNameOf(it) }, icon = { Ico.Card }) { onCard(it) }
    if (card == null) Hint(tr("Hareketlerin ekleneceği kartı seçin.", "Choose the card to add the transactions to."))
    card?.let { k ->
        state.lastCutoff(k)?.let { Hint(tr("Son ekstre kesimi ${it.short()}: bu tarihe kadarki hareketler ekstrede sayılır.",
            "Last statement cut-off ${it.short()}: transactions up to this date count as in the statement.")) }
    }
    val news = plan.count { it.status == LiveImport.Status.NEW }
    Text(tr("${plan.size} hareket okundu · $news yeni", "${plan.size} transactions read · $news new"), fontWeight = FontWeight.Medium)
    plan.forEachIndexed { i, c ->
        val id = gi to i
        val on = id in checked
        Row(
            Modifier.fillMaxWidth().clickable { onChecked(if (on) checked - id else checked + id) }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(on, { onChecked(if (on) checked - id else checked + id) })
            Column(Modifier.weight(1f)) {
                Text(c.tx.description, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(
                    listOfNotNull(
                        c.tx.date.short(),
                        c.tx.installment?.let { "${it.current}/${it.total}" },
                        c.tx.type.label.takeIf { c.tx.type != erp.core.model.TxType.PURCHASE },
                        when (c.status) {
                            LiveImport.Status.DUPLICATE -> tr("zaten eklenmiş", "already added")
                            LiveImport.Status.IN_STATEMENT -> tr("ekstrede", "in statement")
                            LiveImport.Status.NEW -> null
                        },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (c.status == LiveImport.Status.NEW) MaterialTheme.colorScheme.onSurfaceVariant else Semantic.warning,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(displayAmount(c.tx.amount), fontWeight = FontWeight.SemiBold,
                color = if (c.tx.amount.isNegative) Semantic.positive else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Tanınan banka için henüz kartı olmayan yeni kart anahtarı. */
internal fun newCardKey(bank: Bank, last4: String?) = "${bank.name}-${last4 ?: "0000"}"

/**
 * Bölüm için kart tahmini: numarası tutan kart; yoksa o bankanın tek kartı; banka tanınmadıysa tek kart varsa o.
 * Emin olunamazsa null (kullanıcı seçer).
 */
internal fun guessCard(bank: Bank?, last4: String?, known: List<String>, options: List<String>): String? {
    if (bank == null) return known.singleOrNull()
    val exact = newCardKey(bank, last4)
    if (last4 != null && exact in known) return exact
    val sameBank = known.filter { it.startsWith("${bank.name}-") }
    return sameBank.singleOrNull() ?: if (sameBank.isEmpty()) exact.takeIf { it in options } else null
}
