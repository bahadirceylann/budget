package erp.core.budget

import erp.core.model.CardStatement
import kotlinx.datetime.LocalDate

/**
 * Bir ekstre yeni okuyucuyla yeniden ayrıştırıldığında değişen anahtarlar. Kart adı, durumu, kesim günü,
 * kart ödemeleri ve işlem notları eski anahtarlara bağlıdır; bunlar yeni anahtarlara taşınır, yoksa kaybolurlar.
 */
data class Rekey(
    val oldCard: String,
    val newCard: String,
    val oldDate: LocalDate,
    val newDate: LocalDate,
    /** Eski işlem anahtarı ([txKey]) → yeni. */
    val tx: Map<String, String>,
) {
    val isEmpty get() = oldCard == newCard && oldDate == newDate && tx.isEmpty()

    companion object {
        fun of(old: CardStatement, new: CardStatement): Rekey =
            of(old.cardKey(), old.statementDate, old.transactions.map { txKey(old.cardKey(), it) }, new)

        /**
         * İşlemler, sayıları aynıysa sırayla eşlenir (okuyucu yalnızca açıklama ya da tutarı düzeltmiştir);
         * değilse tarih ve tutarı birebir tutan, tek eşi olan işlemler eşlenir.
         */
        fun of(oldCard: String, oldDate: LocalDate, oldTxKeys: List<String>, new: CardStatement): Rekey {
            val newCard = new.cardKey()
            val newKeys = new.transactions.map { txKey(newCard, it) }
            val pairs: List<Pair<String, String>> = if (oldTxKeys.size == newKeys.size) oldTxKeys.zip(newKeys) else {
                fun dateAmount(k: String) = k.split('|', limit = 4).let { p -> if (p.size == 4) p[1] + "|" + p[2] else null }
                val oldBy = oldTxKeys.groupBy(::dateAmount)
                val newBy = newKeys.groupBy(::dateAmount)
                oldBy.mapNotNull { (k, olds) -> newBy[k]?.takeIf { k != null && olds.size == 1 && it.size == 1 }?.let { olds[0] to it[0] } }
            }
            return Rekey(oldCard, newCard, oldDate, new.statementDate, pairs.filter { it.first != it.second }.toMap())
        }
    }
}

/** Değişen anahtarları kullanıcı verisinde uygular. Yeni anahtarda zaten bir kayıt varsa o korunur. */
fun UserData.rekey(changes: List<Rekey>): UserData {
    var d = this
    for (r in changes.filterNot { it.isEmpty }) {
        d = d.copy(
            cardPayments = d.cardPayments.map { p ->
                if (p.cardKey == r.oldCard && p.statementDate == r.oldDate) p.copy(cardKey = r.newCard, statementDate = r.newDate) else p
            },
            cardCycles = d.cardCycles.moveKey(r.oldCard, r.newCard),
            txNotes = r.tx.entries.fold(d.txNotes) { notes, (from, to) -> notes.moveKey(from, to) },
        )
    }
    return d
}

/** Kart anahtarına bağlı ayarlar (ad, aktif/pasif): eski kart anahtarı → yeni. */
fun cardRenames(changes: List<Rekey>): Map<String, String> =
    changes.filter { it.oldCard != it.newCard }.associate { it.oldCard to it.newCard }

fun <V> Map<String, V>.moveKey(from: String, to: String): Map<String, V> {
    if (from == to) return this
    val v = this[from] ?: return this
    return if (to in this) this - from else this - from + (to to v)
}
