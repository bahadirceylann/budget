package erp.app

import erp.core.analysis.MerchantNormalizer

/** Geliştirme aracı: yerel veri dosyasındaki işyeri adlarını ve banka kategorilerini listeler (dışarı bir şey göndermez). */
fun main() {
    val data = DesktopData.open()
    data.store.statements.flatMap { st -> st.transactions.map { st.bank to it } }
        .groupBy { (_, t) -> MerchantNormalizer.normalize(t.description) }
        .entries.sortedByDescending { it.value.size }
        .forEach { (m, list) -> println("$m | ${list.first().second.type} | ${list.mapNotNull { it.second.bankCategory }.distinct()} | ${list.size} | ${list.first().first} | ${list.first().second.description}") }
}
