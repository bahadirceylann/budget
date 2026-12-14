package erp.core.ai

import erp.core.budget.BillType
import erp.core.budget.Currency
import erp.core.budget.Cycle
import erp.core.budget.SpendCategory
import erp.core.budget.formatIn
import erp.core.model.Money
import erp.core.text.tr
import kotlinx.datetime.LocalDate

/**
 * Asistanın ya da doğal dille hızlı girişin önerdiği veri değişikliği. Hiçbiri kendiliğinden uygulanmaz:
 * kullanıcı önizlemede onaylarsa uygulama kodu ([erp.app.AppState]) uygular. Tutarlar her zaman pozitiftir.
 */
sealed interface Action {
    /** Onay kartında gösterilen tek satırlık açıklama. */
    val summary: String

    data class CashSpend(val date: LocalDate, val description: String, val amount: Money, val category: SpendCategory?) : Action {
        override val summary get() = tr("Nakit harcama: $description · ${amount.format()} · ${dateText(date)}", "Cash spending: $description · ${amount.format()} · ${dateText(date)}") + catText(category)
    }

    /** Karta, henüz ekstreye girmemiş harcama olarak eklenir. [cardKey]: "GARANTI-1234"; null ise son kullanılan kart. */
    data class CardSpend(val cardKey: String?, val cardName: String?, val date: LocalDate, val description: String, val amount: Money, val category: SpendCategory?) : Action {
        override val summary get() = tr("Kart harcaması (${cardName ?: "son kullanılan kart"}): $description · ${amount.format()} · ${dateText(date)}",
            "Card spending (${cardName ?: "last used card"}): $description · ${amount.format()} · ${dateText(date)}") + catText(category)
    }

    data class AddSubscription(val name: String, val amount: Money, val currency: Currency, val cycle: Cycle, val nextRenewal: LocalDate) : Action {
        override val summary get() = tr("Abonelik: $name · ${amount.formatIn(currency)} · ${cycle.label.lowercase()} · sonraki ${dateText(nextRenewal)}",
            "Subscription: $name · ${amount.formatIn(currency)} · ${cycle.label.lowercase()} · next ${dateText(nextRenewal)}")
    }

    data class AddBill(val title: String, val type: BillType, val amount: Money, val dueDate: LocalDate, val paid: Boolean) : Action {
        override val summary get() = tr("Fatura: $title (${type.label}) · ${amount.format()} · son ödeme ${dateText(dueDate)}" + if (paid) " · ödendi" else "",
            "Bill: $title (${type.label}) · ${amount.format()} · due ${dateText(dueDate)}" + if (paid) " · paid" else "")
    }

    data class AddIncome(val name: String, val amount: Money, val day: Int) : Action {
        override val summary get() = tr("Düzenli gelir: $name · ${amount.format()} · her ayın $day'i", "Regular income: $name · ${amount.format()} · day $day of each month")
    }

    /** Bu işyerinin bütün işlemleri (sonrakiler dahil) bu kategoride sayılır. */
    data class SetCategory(val merchant: String, val category: SpendCategory) : Action {
        override val summary get() = tr("Kategori kuralı: $merchant → ${category.label}", "Category rule: $merchant → ${category.label}")
    }

    /** [amount] null ise limit kaldırılır. */
    data class SetBudget(val category: SpendCategory, val amount: Money?) : Action {
        override val summary get() = if (amount == null) tr("${category.label} limiti kaldırılsın", "Remove the ${category.label} limit")
            else tr("${category.label} için aylık limit: ${amount.format()}", "Monthly limit for ${category.label}: ${amount.format()}")
    }

    companion object {
        fun dateText(d: LocalDate) = "${d.day.toString().padStart(2, '0')}.${(d.month.ordinal + 1).toString().padStart(2, '0')}.${d.year}"
        private fun catText(c: SpendCategory?) = c?.let { " · ${it.label}" } ?: ""
    }
}
