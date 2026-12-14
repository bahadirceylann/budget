package erp.core

import erp.core.budget.*
import erp.core.io.CsvExport
import erp.core.io.CsvSubscriptionImport
import erp.core.model.Money
import erp.core.text.L10n
import erp.core.text.Language
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubscriptionCsvTest {
    private val today = LocalDate(2026, 12, 3)
    private val subs = listOf(
        Subscription("a", "Claude", Money(2000), Currency.USD, Cycle.MONTHLY, LocalDate(2026, 12, 10), SubscriptionCategory.SOFTWARE,
            paymentMethod = "Enpara", note = "pro; aylık", trialEnd = LocalDate(2026, 12, 20)),
        Subscription("b", "Spotify", Money(5999), renewalAnchor = LocalDate(2026, 12, 15), cycle = Cycle.YEARLY, active = false),
    )

    @AfterTest fun reset() { L10n.language = Language.TURKISH }

    private fun roundTrip(lang: Language) {
        L10n.language = lang
        val csv = CsvExport.subscriptions(subs, today)
        assertTrue(CsvSubscriptionImport.looksLike(csv))
        // Dil değişse de okunabilmeli
        L10n.language = if (lang == Language.TURKISH) Language.ENGLISH else Language.TURKISH
        var n = 0
        val (back, skipped) = CsvSubscriptionImport.parse(csv) { "id${n++}" }
        assertEquals(0, skipped)
        assertEquals(subs.map { listOf(it.name, it.amount, it.currency, it.cycle, it.category, it.paymentMethod, it.active, it.trialEnd, it.note) },
            back.map { listOf(it.name, it.amount, it.currency, it.cycle, it.category, it.paymentMethod, it.active, it.trialEnd, it.note) })
        assertEquals(subs.map { it.nextRenewal(today) }, back.map { it.nextRenewal(today) })
    }

    @Test fun roundTripsTurkishExport() = roundTrip(Language.TURKISH)
    @Test fun roundTripsEnglishExport() = roundTrip(Language.ENGLISH)

    @Test fun bankCsvIsNotTakenForSubscriptions() {
        assertFalse(CsvSubscriptionImport.looksLike("Tarih;Açıklama;Tutar\n01.12.2026;MARKET;100,00"))
    }
}
