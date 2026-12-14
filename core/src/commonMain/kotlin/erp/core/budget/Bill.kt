package erp.core.budget

import erp.core.text.tr

import erp.core.model.Money
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

const val ME = "me"

@Serializable
data class Person(val id: String, val name: String)

@Serializable
enum class BillType(private val trLabel: String, private val enLabel: String, val unit: String?) {
    ELECTRICITY("Elektrik", "Electricity", "kWh"), GAS("Doğalgaz", "Gas", "m³"), WATER("Su", "Water", "m³"), INTERNET("İnternet", "Internet", null),
    PHONE("Telefon", "Phone", null), RENT("Kira", "Rent", null), DUES("Aidat", "Building dues", null), OTHER("Diğer", "Other", null);

    val label get() = tr(trLabel, enLabel)
}

@Serializable
enum class SplitMode(private val trLabel: String, private val enLabel: String) { EQUAL("Eşit", "Equal"), PERCENT("Yüzde", "Percent"), AMOUNT("Tutar", "Amount");

    val label get() = tr(trLabel, enLabel)
}

/**
 * Bir faturaya ortak olan kişi.
 * [value]: PERCENT modunda baz puan (10000 = %100), AMOUNT modunda kuruş, EQUAL modunda kullanılmaz.
 */
@Serializable
data class Participant(val personId: String, val value: Long = 0)

@Serializable
data class Bill(
    val id: String,
    val title: String,
    val type: BillType,
    val amount: Money,
    /** Fatura döneminin herhangi bir günü (ay olarak gösterilir). */
    val period: LocalDate,
    val dueDate: LocalDate,
    val paidDate: LocalDate? = null,
    /** Kim ödedi: [ME] ya da bir kişi kimliği. Ödenmediyse null. */
    val paidBy: String? = null,
    val splitMode: SplitMode = SplitMode.EQUAL,
    /** Boşsa fatura tamamen bana ait. */
    val participants: List<Participant> = emptyList(),
    val consumption: Double? = null,
    val note: String = "",
) {
    val isPaid get() = paidBy != null
    val isShared get() = participants.size > 1
    fun shares(): Map<String, Money> = Splitter.split(amount, splitMode, participants)
    fun myShare(): Money = if (participants.isEmpty()) amount else shares()[ME] ?: Money.ZERO
    val unitPrice: Double? get() = consumption?.takeIf { it > 0 }?.let { amount.minor / 100.0 / it }
}

/** Kişiler arası el ile kaydedilen ödeme: [from] kişisi [to] kişisine [amount] ödedi. */
@Serializable
data class Settlement(val id: String, val from: String, val to: String, val amount: Money, val date: LocalDate, val note: String = "")

object Splitter {
    /**
     * Tutarı katılımcılara böler. Kuruş farkları sırayla dağıtılır, böylece paylar toplamı her zaman
     * faturanın tutarına eşittir.
     */
    fun split(total: Money, mode: SplitMode, participants: List<Participant>): Map<String, Money> {
        if (participants.isEmpty()) return mapOf(ME to total)
        val ids = participants.map { it.personId }
        val raw: List<Long> = when (mode) {
            SplitMode.EQUAL -> List(ids.size) { total.minor / ids.size }
            SplitMode.PERCENT -> participants.map { total.minor * it.value / 10_000 }
            SplitMode.AMOUNT -> participants.map { it.value }
        }
        val positive = raw.map { it.coerceAtLeast(0) }
        val rawSum = positive.sum()
        // Paylar toplamı tutarı aşıyorsa (yüzdeler %100'ü geçmiş ya da girilen tutarlar fazla; eski / içe aktarılmış
        // veride olabilir) paylar orantılı küçültülür: hiçbir pay eksiye düşmez, toplam tutarı geçmez
        val result = (if (rawSum > total.minor && rawSum > 0)
            positive.map { (it.toDouble() * total.minor / rawSum).toLong() } else positive).toMutableList()
        var remainder = total.minor - result.sum()
        if (mode == SplitMode.AMOUNT && rawSum <= total.minor) {
            // Girilen tutarlar toplamı tutmuyorsa eksik kalan fark ilk katılımcıya yazılır
            result[0] += remainder
        } else {
            var i = 0
            while (remainder > 0) { result[i % result.size] += 1; remainder--; i++ }
        }
        // Aynı kişi iki kez eklenmişse payları toplanır (Map'e yazarken ilki ezilip kuruşlar kaybolmasın)
        val out = LinkedHashMap<String, Money>()
        ids.zip(result).forEach { (id, v) -> out[id] = (out[id] ?: Money.ZERO) + Money(v) }
        return out
    }
}

/** Kişi bazında bakiye: pozitif = bana borçlu, negatif = ben ona borçluyum. */
object Ledger {
    fun balances(bills: List<Bill>, settlements: List<Settlement>): Map<String, Money> {
        val bal = mutableMapOf<String, Long>()
        for (b in bills) {
            val payer = b.paidBy ?: continue
            if (!b.isShared) continue
            for ((person, share) in b.shares()) {
                if (person == payer) continue
                when {
                    payer == ME -> bal[person] = (bal[person] ?: 0) + share.minor       // bana borçlu
                    person == ME -> bal[payer] = (bal[payer] ?: 0) - share.minor        // ben borçluyum
                }
            }
        }
        for (s in settlements) {
            when {
                s.to == ME -> bal[s.from] = (bal[s.from] ?: 0) - s.amount.minor   // bana ödedi
                s.from == ME -> bal[s.to] = (bal[s.to] ?: 0) + s.amount.minor     // ben ödedim
            }
        }
        return bal.mapValues { Money(it.value) }.filterValues { !it.isZero }
    }

    /**
     * Bir kişiyle hesaplaşmanın düz metin özeti (mesajla gönderilmek üzere): ortak ödenmiş faturalar,
     * kişiler arası ödemeler ve son bakiye. Yalnızca o kişiyi ilgilendiren satırlar yer alır.
     */
    fun summary(personId: String, personName: String, bills: List<Bill>, settlements: List<Settlement>, fmt: (Money) -> String, date: (LocalDate) -> String): String {
        val lines = mutableListOf(tr("Hesap özeti — $personName", "Summary — $personName"), "")
        val related = bills.filter { b -> b.isShared && b.paidBy != null && b.participants.any { it.personId == personId } && (b.paidBy == ME || b.participants.any { it.personId == ME }) }
            .sortedBy { it.period }
        if (related.isNotEmpty()) {
            lines += tr("Faturalar:", "Bills:")
            related.forEach { b ->
                val shares = b.shares()
                val part = when {
                    b.paidBy == ME -> tr("ben ödedim, senin payın ${fmt(shares[personId] ?: Money.ZERO)}", "I paid, your share ${fmt(shares[personId] ?: Money.ZERO)}")
                    b.paidBy == personId -> tr("sen ödedin, benim payım ${fmt(shares[ME] ?: Money.ZERO)}", "you paid, my share ${fmt(shares[ME] ?: Money.ZERO)}")
                    else -> return@forEach
                }
                lines += "- ${b.title} (${date(b.period)}): ${fmt(b.amount)} — $part"
            }
            lines += ""
        }
        val pays = settlements.filter { (it.from == personId && it.to == ME) || (it.from == ME && it.to == personId) }.sortedBy { it.date }
        if (pays.isNotEmpty()) {
            lines += tr("Ödemeler:", "Payments:")
            pays.forEach { s -> lines += "- ${date(s.date)}: " + (if (s.from == ME) tr("ben sana", "I paid you") else tr("sen bana", "you paid me")) + " ${fmt(s.amount)}" }
            lines += ""
        }
        val bal = balances(bills, settlements)[personId] ?: Money.ZERO
        lines += when {
            bal.isZero -> tr("Hesap kapalı.", "All settled.")
            bal.isNegative -> tr("Sonuç: ben sana ${fmt(bal.abs())} borçluyum.", "Result: I owe you ${fmt(bal.abs())}.")
            else -> tr("Sonuç: sen bana ${fmt(bal)} borçlusun.", "Result: you owe me ${fmt(bal)}.")
        }
        return lines.joinToString("\n")
    }
}
