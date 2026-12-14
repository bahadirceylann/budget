package erp.core

import erp.core.budget.*
import erp.core.io.Csv
import erp.core.io.CsvExport
import erp.core.io.CsvImport
import erp.core.io.CsvSubscriptionImport
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

/** İkinci inceleme raporunun orta maddeleri (2.3, 2.5, 2.7, 2.8). */
class ReportMediumFixesTest {
    private fun st(last4: String, cut: LocalDate, vararg tx: StatementTransaction, bank: Bank = Bank.GARANTI, liveOf: String? = null) =
        CardStatement(bank, last4, cut, cut, Money(0), Money(0), Money(0), transactions = tx.toList(), liveOf = liveOf)
    private fun t(date: LocalDate, desc: String, minor: Long) = StatementTransaction(date, desc, Money(minor), TxType.PURCHASE)

    // 2.3 ----------------------------------------------------------------------------------------------

    @Test fun chargeCheckLooksAtTheSubscriptionsOwnCard() {
        val sub = Subscription("s", "Netflix", Money(229_99), renewalAnchor = LocalDate(2026, 8, 5), matchText = "NETFLIX")
        val a = st("1111", LocalDate(2026, 11, 10), t(LocalDate(2026, 11, 5), "NETFLIX.COM", 229_99))
        val b = st("2222", LocalDate(2026, 11, 12), t(LocalDate(2026, 11, 6), "NETFLIX.COM", 229_99))
        assertEquals(ChargeCheck.Result.OK, ChargeCheck.check(sub, listOf(a, b))!!.result, "iki kartta birer çekim çift değildir")
        // Bugün tarihli güncel hareketler dönemi kaydırıp "çekilmedi" dedirtmez
        val live = st("1111", LocalDate(2026, 12, 8), t(LocalDate(2026, 12, 8), "KAHVE", 50_00), liveOf = "GARANTI-1111")
        assertEquals(ChargeCheck.Result.OK, ChargeCheck.check(sub, listOf(a, live))!!.result)
    }

    // 2.5 ----------------------------------------------------------------------------------------------

    @Test fun twoDumpsInOneMonthAreNotARecurringCharge() {
        val d = LocalDate(2026, 11, 14)
        val one = st("1111", LocalDate(2026, 11, 20), t(d, "MOBILYA DUKKANI", 4_500_00), bank = Bank.OTHER)
        val two = st("1111", LocalDate(2026, 11, 28), t(LocalDate(2026, 11, 22), "MOBILYA DUKKANI", 4_500_00), bank = Bank.OTHER)
        assertTrue(Detector.subscriptions(listOf(one, two), UserData()).none { "MOBILYA" in it.name.uppercase() })
        val dec = st("1111", LocalDate(2026, 12, 20), t(LocalDate(2026, 12, 14), "MOBILYA DUKKANI", 4_500_00), bank = Bank.OTHER)
        assertTrue(Detector.subscriptions(listOf(one, dec), UserData()).any { "MOBILYA" in it.name.uppercase() })
    }

    // 2.7 ----------------------------------------------------------------------------------------------

    @Test fun multiLineNotesSurviveExportAndImport() {
        val sub = Subscription("s", "Müzik; aile", Money(59_99), renewalAnchor = LocalDate(2026, 12, 9), note = "1. satır\n2. satır \"tırnak\"")
        val text = CsvExport.subscriptions(listOf(sub), LocalDate(2026, 12, 8))
        val (back, skipped) = CsvSubscriptionImport.parse(text) { "yeni" }
        assertEquals(0, skipped)
        assertEquals(sub.note, back.single().note)
        assertEquals(sub.name, back.single().name)
    }

    @Test fun singleColumnTextWithCommasIsNotSplit() {
        assertEquals(';', Csv.detectDelimiter("Merhaba, dünya\nBir, iki, üç, dört\nTek"))
        assertEquals(',', Csv.detectDelimiter("Tarih,Açıklama,Tutar\n01.12.2026,KAHVE,50\n02.12.2026,MARKET,300"))
    }

    @Test fun salaryInAnAccountDumpIsNotARefund() {
        val csv = "Tarih;Açıklama;Tutar\n01.12.2026;MARKET;-300,00\n02.12.2026;KAFE;-50,00\n02.12.2026;ECZANE;-120,00\n03.12.2026;MAAS;30.000,00\n04.12.2026;MARKET IADE;40,00"
        val txs = CsvImport.preview(csv, "Hesap", "1234").statement.transactions
        assertEquals(TxType.PAYMENT, txs.single { it.description == "MAAS" }.type, "maaş harcamadan düşmemeli")
        assertEquals(TxType.REFUND, txs.single { it.description == "MARKET IADE" }.type)
    }

    // 2.8 ----------------------------------------------------------------------------------------------

    @Test fun goalInstallmentsStartWhenBoughtAndContinueAfterwards() {
        val today = LocalDate(2026, 12, 8)
        val dec = LocalDate(2026, 12, 1); val jan = LocalDate(2027, 1, 1); val jun = LocalDate(2027, 6, 1)
        val g = PurchaseGoal("g", "Laptop", Money(60_000_00), installments = 6, createdAt = today)
        // Tarihsiz plan: alındığı ay bilinmiyor, taksit bütçeye girmez
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(g), dec, today))
        // Aralık'ta alındı: bu ayın taksiti kart ekstresinden gelir, Ocak–Mayıs plan sürer, Haziran'da biter
        val bought = g.copy(status = GoalStatus.BOUGHT, doneDate = today, paidAmount = Money(60_000_00))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(bought), dec, today))
        assertEquals(Money(10_000_00), GoalPlanner.forMonth(listOf(bought), jan, today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(bought), jun, today))
        assertEquals(Money.ZERO, GoalPlanner.forMonth(listOf(g.copy(status = GoalStatus.DROPPED)), jan, today))
    }
}
