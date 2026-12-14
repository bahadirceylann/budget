package erp.core.budget

import erp.core.text.tr

import erp.core.model.Money
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

@Serializable
enum class Currency(val symbol: String) {
    TRY("TL"), USD("USD"), EUR("EUR"), GBP("GBP"),
    /** Gram altın: kur 1 gramın TL karşılığıdır. */
    XAU("gr altın");

    companion object {
        /** Abonelik gibi ödemelerde seçilebilenler. */
        val payment = listOf(TRY, USD, EUR)
    }
}

@Serializable
enum class Cycle(internal val trLabel: String, internal val enLabel: String, private val days: Int, private val months: Int, val perMonth: Double) {
    WEEKLY("Haftalık", "Weekly", 7, 0, 52.0 / 12),
    MONTHLY("Aylık", "Monthly", 0, 1, 1.0),
    QUARTERLY("3 aylık", "Quarterly", 0, 3, 1.0 / 3),
    YEARLY("Yıllık", "Yearly", 0, 12, 1.0 / 12);

    val label get() = tr(trLabel, enLabel)


    /**
     * [start]'tan [k] dönem sonrası. Her zaman başlangıçtan hesaplanır; böylece 31 Ocak'ta başlayan
     * abonelik Şubat'ta 28'ine düşse de Mart'ta yine 31'ine döner.
     */
    fun nth(start: LocalDate, k: Int): LocalDate = start.plus(DatePeriod(days = days * k, months = months * k))

    /**
     * [start]'tan itibaren [date]'e eşit ya da sonraki ilk yenilemenin sıra numarası. Dönem sayısından bağımsız:
     * önce alt sınır tahmin edilir (bir ay en fazla 31 gün sayılır), sonra birkaç adımda ilerlenir.
     */
    fun indexOnOrAfter(start: LocalDate, date: LocalDate): Int {
        if (date <= start) return 0
        val maxPeriodDays = days + months * 31
        var k = if (maxPeriodDays <= 0) 0 else (start.daysUntil(date) / maxPeriodDays).coerceAtLeast(0)
        while (nth(start, k) < date) k++
        return k
    }
}

/** [start]'tan itibaren [today]'e eşit ya da sonraki ilk yenileme tarihi. */
fun Cycle.nextOnOrAfter(start: LocalDate, today: LocalDate): LocalDate = nth(start, indexOnOrAfter(start, today))

/** Tutarı yüzdeyle çarpar, kuruşa yuvarlar. */
fun Money.timesRatio(r: Double) = Money((minor * r).roundToLong())

fun Money.formatIn(currency: Currency) =
    if (currency == Currency.TRY) format() else format(withSymbol = false) + " " + currency.symbol
