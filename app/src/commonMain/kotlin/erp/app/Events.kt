package erp.app

import androidx.compose.ui.graphics.Color
import erp.core.text.tr
import androidx.compose.ui.graphics.vector.ImageVector
import erp.app.ui.*
import erp.core.budget.*
import erp.core.model.CardStatement
import erp.core.budget.CardSchedule
import erp.core.budget.cardKey
import erp.core.model.Money
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Takvimde, yaklaşan ödemelerde ve bildirimlerde gösterilen tek bir ödeme / gelir olayı. */
data class PayEvent(
    val date: LocalDate,
    val kind: Kind,
    val title: String,
    val subtitle: String,
    /** TL ya da kendi para biriminde gösterim metni; bilinmiyorsa null (ör. ekstre bekleniyor). */
    val amountText: String?,
    val amount: Money?,
    val icon: ImageVector,
    val color: Color,
    val done: Boolean = false,
    val bill: Bill? = null,
    val statement: CardStatement? = null,
    val subscription: Subscription? = null,
) {
    enum class Kind(private val text: () -> String) { CARD({ tr("Kart", "Card") }), SUBSCRIPTION({ tr("Abonelik", "Subscription") }), BILL({ tr("Fatura", "Bill") }), INCOME({ tr("Gelir", "Income") }), TRIAL({ tr("Deneme bitişi", "Trial ends") }), CUTOFF({ tr("Hesap kesim", "Cut-off") });
        val label get() = text()
    }

    /** Ödeme olarak sayılanlar (gelir, deneme bitişi ve hesap kesimi hariç). */
    val isPayment get() = kind == Kind.CARD || kind == Kind.SUBSCRIPTION || kind == Kind.BILL
}

/** [from]..[to] (ikisi dahil) arasındaki tüm olaylar, tarihe göre. */
fun paymentEvents(state: AppState, from: LocalDate, to: LocalDate): List<PayEvent> {
    val out = mutableListOf<PayEvent>()
    fun inRange(d: LocalDate) = d >= from && d <= to

    state.latest.forEach { c ->
        // Bu ekstrenin son ödemesi ve banka bildirdiyse bir sonrakinin
        if (inRange(c.dueDate)) {
            val ps = state.paymentStatus(c)
            out += PayEvent(
                c.dueDate, PayEvent.Kind.CARD, tr("${state.cardName(c)} kart ödemesi", "${state.cardName(c)} card payment"),
                when {
                    ps.fullyPaid -> tr("Ödendi", "Paid")
                    !ps.paid.isZero -> tr("Ödenen ${ps.paid.fmt()} · asgari ${c.minimumPayment.fmt()}", "Paid ${ps.paid.fmt()} · minimum ${c.minimumPayment.fmt()}") + if (ps.minimumCovered) tr(" karşılandı", " covered") else ""
                    else -> tr("Asgari ${c.minimumPayment.fmt()}", "Minimum ${c.minimumPayment.fmt()}")
                },
                ps.remaining.fmt(), ps.remaining, Ico.Card, c.bank.gradient[1], done = ps.fullyPaid, statement = c,
            )
        }
        // Sonraki dönemler: elle girilen kesim günleri ya da ekstrenin / bankanın verdiği tarihlerle
        val manual = state.cardCycle(c.cardKey()) != null
        CardSchedule.upcoming(c, state.cardCycle(c.cardKey()), to, state.cardHistory(c.cardKey())).forEach { p ->
            if (inRange(p.cut)) out += PayEvent(p.cut, PayEvent.Kind.CUTOFF, tr("Kesim · ${state.cardName(c)}", "Cut-off · ${state.cardName(c)}"),
                tr("Bu tarihten sonraki harcamalar bir sonraki ekstreye kalır", "Spending after this date goes on the next statement") + if (manual) tr(" · elle girilen gün", " · day set manually") else "",
                null, null, Ico.Scissors, c.bank.gradient[1], statement = c)
            if (p.due != c.dueDate && inRange(p.due)) out += PayEvent(p.due, PayEvent.Kind.CARD, tr("${state.cardName(c)} kart ödemesi", "${state.cardName(c)} card payment"),
                tr("${p.cut.short()} kesimli ekstre · tutar kesimde belli olur", "Statement cut on ${p.cut.short()} · amount known at cut-off") + if (manual) tr(" · elle girilen gün", " · day set manually") else "",
                null, null, Ico.Card, c.bank.gradient[1], statement = c)
        }
    }
    state.data.subscriptions.filter { it.active }.forEach { s ->
        // Başlangıç ne kadar eski olursa olsun aralığın ilk tahsilinden başla; sınır dönem sayısı değil tarih
        var k = s.cycle.indexOnOrAfter(s.renewalAnchor, from)
        while (true) {
            val d = s.cycle.nth(s.renewalAnchor, k++)
            if (d > to) break
            // Ücretsiz deneme sürerken ücret çekilmez (plan da bu ayı saymaz): ödeme olayı ve hatırlatması deneme bitiminden başlar
            if (d >= from && s.trialEnd.let { t -> t == null || d >= t }) out += PayEvent(
                d, PayEvent.Kind.SUBSCRIPTION, s.name, tr("Abonelik · ${s.cycle.label}${s.paymentMethod?.let { " · $it" } ?: ""}", "Subscription · ${s.cycle.label}${s.paymentMethod?.let { " · $it" } ?: ""}"),
                s.amount.fmtIn(s.currency), state.toTry(s.amount, s.currency), s.category.icon, s.category.color, subscription = s,
            )
        }
        s.trialEnd?.takeIf(::inRange)?.let { d ->
            out += PayEvent(d, PayEvent.Kind.TRIAL, tr("${s.name} denemesi bitiyor", "${s.name} trial ends"), tr("Bu tarihten sonra ücretli: ${s.amount.fmtIn(s.currency)}", "Paid after this date: ${s.amount.fmtIn(s.currency)}"),
                null, null, Ico.Clock, Semantic.warning, subscription = s)
        }
    }
    state.data.bills.filter { inRange(it.dueDate) }.forEach { b ->
        out += PayEvent(
            b.dueDate, PayEvent.Kind.BILL, b.title, tr("Fatura · ${b.type.label}", "Bill · ${b.type.label}") + if (b.isShared) tr(" · payım ${b.myShare().fmt()}", " · my share ${b.myShare().fmt()}") else "",
            b.amount.fmt(), b.amount, b.type.icon, b.type.color, done = b.isPaid, bill = b,
        )
    }
    state.data.incomes.filter { it.active }.forEach { inc ->
        var m = LocalDate(from.year, from.month, 1)
        while (m <= to) {
            val last = m.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).day
            val d = LocalDate(m.year, m.month, inc.day.coerceAtMost(last))
            if (inRange(d)) out += PayEvent(d, PayEvent.Kind.INCOME, inc.name, tr("Gelir", "Income"), "+" + inc.amount.fmt(), inc.amount, Ico.Coins, Semantic.positive)
            m = m.plus(DatePeriod(months = 1))
        }
    }
    return out.sortedWith(compareBy({ it.date }, { it.kind.ordinal }))
}
