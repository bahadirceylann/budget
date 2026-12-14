package erp.app

import erp.core.budget.Currency

/**
 * Döviz kurları: yalnızca elle girilir (denetim raporu 6.1: AppState'ten ayrıldı).
 * Uygulama internete bağlanmaz; TCMB'den otomatik kur alma App Review öncesi kaldırıldı.
 */
class FxService(private val state: AppState) {
    fun setRate(c: Currency, rate: Double?) =
        state.update { d -> d.copy(fxRates = if (rate != null && rate > 0) d.fxRates + (c to rate) else d.fxRates - c) }
}
