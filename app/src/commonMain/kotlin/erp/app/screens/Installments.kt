package erp.app.screens

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import erp.app.AppState
import erp.app.id
import erp.app.ui.*
import erp.core.analysis.MerchantNormalizer
import erp.core.model.Money
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.model.StatementTransaction
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus

private val monthNames get() = erp.core.text.monthsLong
private fun monthYear(d: kotlinx.datetime.LocalDate) = "${monthNames[d.month.ordinal]} ${d.year}"

internal data class InstallmentSplit(val active: List<StatementTransaction>, val cancelled: Int)

/** Bir ekstredeki taksitli alışverişler; iadeyle iptal edilenler (açıklama, tutar ve taksit sayısı tutan) birer birer düşülür. */
internal fun activeInstallments(txs: List<StatementTransaction>): InstallmentSplit {
    val refunds = txs.filter { it.installment != null && it.type == TxType.REFUND }.toMutableList()
    var cancelled = 0
    fun key(d: String) = erp.core.text.TrText.fold(d).filter(Char::isLetterOrDigit).take(8)
    val active = txs.filter { it.installment != null && it.type == TxType.PURCHASE }.filter { tx ->
        fun same(r: StatementTransaction) = r.amount == -tx.amount && r.installment?.total == tx.installment?.total
        // Önce birebir açıklama; banka açıklamayı kısaltmışsa aynı tutar + taksit sayısı + işyeri adının başı
        var i = refunds.indexOfFirst { same(it) && it.description == tx.description }
        if (i < 0) i = refunds.indexOfFirst { same(it) && key(it.description).let { k -> k.isNotEmpty() && (key(tx.description).startsWith(k) || k.startsWith(key(tx.description))) } }
        if (i >= 0) { refunds.removeAt(i); cancelled++; false } else true
    }
    return InstallmentSplit(active, cancelled)
}

@Composable
fun InstallmentsScreen(state: AppState) {
    // İptal edilen taksitler (Garanti'de "+" ile gelen aynı taksit) listeden düşülür: her iptal aynı karttaki
    // tek bir alışverişi düşer, böylece aynı açıklama ve tutardaki ikinci alışveriş listede kalır
    val perCard = state.latest.map { st -> st to activeInstallments(st.transactions) }
    val active = perCard.flatMap { (st, r) -> r.active.map { st to it } }

    // Banka kendi toplamlarını veriyorsa o kart için onları esas al (kuruş yuvarlaması bankayla birebir tutsun);
    // ama o kartta iptal varsa bankanın toplamı iptal edilenleri de içerebilir, satırlardan hesaplanır
    val remainingTotal = perCard.filter { it.second.active.isNotEmpty() }.map { (st, r) ->
        st.remainingInstallmentTotal.takeIf { r.cancelled == 0 } ?: r.active.map { tx -> tx.amount * tx.installment!!.remaining }.sum()
    }.sum()
    val monthlyTotal = perCard.filter { it.second.active.isNotEmpty() }.map { (st, r) ->
        st.monthlyInstallmentTotal.takeIf { r.cancelled == 0 } ?: r.active.map { it.amount }.sum()
    }.sum()
    ScreenScaffold(erp.app.Screen.INSTALLMENTS.title) {
        ResponsiveRow(compactColumns = 2) {
            Kpi(tr("Aktif taksitli işlem", "Active installment purchases"), null, Modifier.cell(), text = "${active.count { it.second.installment!!.remaining > 0 }}", icon = Ico.Layers)
            Kpi(tr("Aylık taksit yükü", "Monthly installments"), monthlyTotal, Modifier.cell(), icon = Ico.Calendar, accent = Semantic.warning)
            Kpi(tr("Kalan taksit borcu", "Remaining installment debt"), remainingTotal, Modifier.cell(), icon = Ico.Wallet, accent = Color(0xFF6E56CF), hint = tr("Henüz ekstreye yansımamış taksitler", "Installments not yet on a statement"))
        }
        Spacer(Modifier.height(24.dp))
        // Taksitler ekstre bazında ilerler: son ekstreden sonraki 6 ekstre
        val base = state.latest.maxOfOrNull { it.statementDate } ?: state.today
        Panel {
            SectionTitle(tr("Önümüzdeki ekstreler", "Upcoming statements"), icon = Ico.Calendar)
            val months = (1..6).map { offset ->
                val label = base.plus(DatePeriod(months = offset)).let { monthYear(it) }
                val target = base.plus(DatePeriod(months = offset))
                // Her kart kendi ekstre tarihinden sayılır: farklı ayda kesilmiş kartın taksiti bir ay kaymasın
                label to active.filter { (st, tx) ->
                    val ahead = (target.year * 12 + target.month.ordinal) - (st.statementDate.year * 12 + st.statementDate.month.ordinal)
                    ahead >= 1 && tx.installment!!.remaining >= ahead
                }.map { it.second.amount }.sum()
            }
            val max = months.maxOfOrNull { it.second.minor }?.takeIf { it > 0 } ?: 1
            months.forEach { (label, amount) ->
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.width(adaptive(120.dp, 104.dp)), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Meter(amount.minor.toFloat() / max, Modifier.weight(1f))
                    Text(amount.fmt(), Modifier.widthIn(min = adaptive(120.dp, 96.dp)).padding(start = 10.dp), fontWeight = FontWeight.Medium,
                        maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        val compact = LocalCompact.current
        Panel(padding = 0.dp) {
            active.forEachIndexed { i, (st, tx) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val inst = tx.installment!!
                if (compact) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTile(Ico.Layers, st.bank.gradient[1], 36.dp); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(MerchantNormalizer.normalize(tx.description), fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(tr("${tx.date.short()} · toplam ${inst.totalAmount.fmt()}", "${tx.date.short()} · total ${inst.totalAmount.fmt()}"), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(tr("${tx.amount.fmt()}/ay", "${tx.amount.fmt()}/mo"), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 46.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Meter(inst.current.toFloat() / inst.total, Modifier.weight(1f), color = st.bank.gradient[1], height = 6.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(tr("${inst.current}/${inst.total} · ${inst.remaining} taksit kaldı", "${inst.current}/${inst.total} · ${inst.remaining} left"), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Ico.Layers, st.bank.gradient[1], 36.dp); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(MerchantNormalizer.normalize(tx.description), fontWeight = FontWeight.Medium)
                            Text(tr("${tx.date.long()} · toplam ${inst.totalAmount.fmt()}", "${tx.date.long()} · total ${inst.totalAmount.fmt()}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(Modifier.width(160.dp)) {
                            Meter(inst.current.toFloat() / inst.total, color = st.bank.gradient[1])
                            Text(tr("${inst.current}/${inst.total} · ${inst.remaining} taksit kaldı", "${inst.current}/${inst.total} · ${inst.remaining} left"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(tr("${tx.amount.fmt()}/ay", "${tx.amount.fmt()}/mo"), Modifier.width(140.dp).padding(start = 16.dp), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (active.isEmpty()) Text(tr("Aktif taksit yok", "No active installments"), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.latest.filter { it.remainingInstallmentTotal != null }.forEach { st ->
            Spacer(Modifier.height(8.dp))
            Text(
                tr("${st.bank.displayName} kendi ekstresinde: aylık taksit ${st.monthlyInstallmentTotal?.fmt()}, kalan ${st.remainingInstallmentTotal?.fmt()}", "On the ${st.bank.displayName} statement: monthly installments ${st.monthlyInstallmentTotal?.fmt()}, remaining ${st.remainingInstallmentTotal?.fmt()}"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
