package erp.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import erp.core.budget.Currency
import erp.core.model.Money

/** Tutarları gizleme (ekran paylaşırken). Açıkken tüm tutarlar "•••" olarak çizilir. */
object Privacy {
    var hidden by mutableStateOf(false)
}

/** Arayüzde tutar gösterirken her zaman bu kullanılır; gizlilik açıksa tutarı saklar. */
fun Money.fmt(withSymbol: Boolean = true): String =
    if (Privacy.hidden) "•••" + if (withSymbol) " TL" else "" else format(withSymbol)

fun Money.fmtIn(currency: Currency): String =
    if (currency == Currency.TRY) fmt() else fmt(withSymbol = false) + " " + currency.symbol
