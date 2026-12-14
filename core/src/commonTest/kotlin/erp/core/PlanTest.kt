package erp.core

import erp.core.analysis.summary
import erp.core.budget.*
import erp.core.io.CsvImport
import erp.core.io.CsvStatementParser
import erp.core.model.*
import erp.core.parse.StatementParsers
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanTest {
    private fun tx(desc: String, amount: Long, date: LocalDate = LocalDate(2026, 12, 2), type: TxType = TxType.PURCHASE, bankCat: String? = null) =
        StatementTransaction(date, desc, Money(amount), type, bankCategory = bankCat)

    @Test
    fun categorizerUsesKeywordsBankHintsAndRules() {
        assertEquals(SpendCategory.FOOD, Categorizer.categorize(tx("ESİNTİ CAFE ANKARA TR", 100)))
        assertEquals(SpendCategory.MARKET, Categorizer.categorize(tx("ALTUNBILEKLER GIDA ANKARA TR", 100)))
        assertEquals(SpendCategory.BILLS, Categorizer.categorize(tx("100005739828 BASKENT DOGALGA FAT.ÖDE.", 100)))
        assertEquals(SpendCategory.ENTERTAINMENT, Categorizer.categorize(tx("PAYTR /BUBILET IZMIR TR", 100)))
        assertEquals(SpendCategory.TRANSPORT, Categorizer.categorize(tx("EGO KART SANAL ANKARA TU", 100)))
        assertEquals(SpendCategory.DIGITAL, Categorizer.categorize(tx("GOOGLE *YouTube Member", 100)))
        assertEquals(SpendCategory.FINANCE, Categorizer.categorize(tx("Faiz", 100, type = TxType.INTEREST)))
        assertEquals(SpendCategory.FOOD, Categorizer.categorize(tx("XYZ LTD", 100, bankCat = "Cafe & Restaurant")))
        val t = tx("ER-SE TURIZM GIDA TIC V ANKARA TR", 100)
        val rules = mapOf(Categorizer.merchantKey(t.description) to SpendCategory.FOOD)
        assertEquals(SpendCategory.FOOD, Categorizer.categorize(t, rules))
    }

    @Test
    fun monthPlanAvoidsDoubleCounting() {
        val st = CardStatement(
            Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            monthlyInstallmentTotal = Money(50_000),
            transactions = listOf(
                tx("ESINTI CAFE", 10_000), tx("NETFLIX.COM", 22_999), tx("MIGROS", 40_000),
                tx("İADE MIGROS", -5_000, type = TxType.REFUND),
                tx("OLD CAFE", 7_000, date = LocalDate(2026, 11, 28)),
            ),
        )
        val data = UserData(
            incomes = listOf(Income("i", "Maaş", Money(3_000_000), 15)),
            subscriptions = listOf(Subscription("s", "Netflix", Money(22_999), renewalAnchor = LocalDate(2026, 11, 5))),
            budgets = mapOf(SpendCategory.MARKET to Money(30_000)),
        )
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(67_999), plan.spent)
        assertEquals(Money(45_000), plan.flexibleSpent)               // Netflix sabit giderde sayılıyor
        assertEquals(Money(3_000_000 - 22_999 - 50_000 - 45_000), plan.leftToSpend)
        assertEquals(setOf(SpendCategory.MARKET), plan.overLimit)
    }

    @Test
    fun oneOffDigitalSpendCountsButRegisteredSubscriptionsOnlyOnce() {
        val st = CardStatement(
            Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            transactions = listOf(
                tx("WL *STEAM PURCHASE", 250_000),                 // aboneliği olmayan dijital alışveriş
                tx("MACFIT KIZILAY ANKARA", 90_000),               // spor salonu aboneliği (dijital değil)
                tx("GOOGLE *YouTube Member", 7_999),               // eşleştirme metni yok, adın ilk kelimesiyle eşleşir
            ),
        )
        val data = UserData(
            incomes = listOf(Income("i", "Maaş", Money(3_000_000), 15)),
            subscriptions = listOf(
                Subscription("m", "MACFit", Money(90_000), renewalAnchor = LocalDate(2026, 11, 2)),
                Subscription("y", "YouTube Premium", Money(7_999), renewalAnchor = LocalDate(2026, 11, 2)),
                // Denemesi ay sonundan sonra bitiyor: bu ay ücret çekilmez
                Subscription("t", "Disney Plus", Money(34_999), renewalAnchor = LocalDate(2026, 12, 20), trialEnd = LocalDate(2027, 1, 5)),
            ),
        )
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(97_999), plan.subscriptions)
        assertEquals(Money(250_000), plan.flexibleSpent)
        assertEquals(Money(3_000_000 - 97_999 - 250_000), plan.leftToSpend)
    }

    @Test
    fun billPaymentsCountOnceWhetherOrNotBillsAreTracked() {
        val elec = tx("CK BASKENT ELEKTRIK FAT.ODE.", 120_000)
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            transactions = listOf(elec))
        assertEquals(SpendCategory.BILLS, Categorizer.categorize(elec))
        val month = LocalDate(2026, 12, 3)
        // Fatura kaydı yok: kart hareketi kalan bütçeden düşer
        val untracked = BudgetPlanner.plan(month, UserData(), listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(120_000), untracked.flexibleSpent)
        // Fatura kaydı var: fatura kaydından sayılır, kart hareketi ikinci kez düşmez
        val bill = Bill("b", "Elektrik", BillType.ELECTRICITY, Money(120_000), LocalDate(2026, 11, 1), LocalDate(2026, 12, 2))
        val tracked = BudgetPlanner.plan(month, UserData(bills = listOf(bill)), listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(120_000), tracked.bills)
        assertEquals(Money.ZERO, tracked.flexibleSpent)
    }

    @Test
    fun portfolioCostIncludesCardFees() {
        val st = CardStatement(Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            transactions = listOf(tx("FAIZ", 10_000, type = TxType.INTEREST), tx("KKDF", 3_000, type = TxType.TAX), tx("KART AIDATI", 85_000, type = TxType.FEE)))
        val s = listOf(st).summary()
        assertEquals(st.costOfCredit, s.costOfCredit)
        assertEquals(Money(98_000), s.costOfCredit)
        assertEquals(Money(13_000 * 12 + 85_000), s.annualizedCost)
    }

    @Test
    fun cardDuesAreFeesButBuildingDuesAreNot() {
        val c = erp.core.parse.Classifier
        assertEquals(TxType.FEE, c.classify("KART AIDATI", Money(50_000)))
        assertEquals(TxType.FEE, c.classify("YILLIK KART UCRETI", Money(50_000)))
        assertEquals(TxType.PURCHASE, c.classify("SITE YONETIMI AIDAT ANKARA", Money(150_000)))
        assertEquals(SpendCategory.BILLS, Categorizer.categorize(tx("SITE YONETIMI AIDAT ANKARA", 150_000)))
    }

    @Test
    fun installmentFallbackSkipsFinishedInstallmentsAndPlanCountsFees() {
        fun inst(desc: String, amount: Long, cur: Int, total: Int) =
            StatementTransaction(LocalDate(2026, 11, 2), desc, Money(amount), TxType.PURCHASE, installment = Installment(cur, total, Money(amount * total)))
        val st = CardStatement(
            Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            transactions = listOf(
                inst("TELEFON", 10_000, 2, 6), inst("BUZDOLABI", 20_000, 6, 6),
                tx("Faiz", 3_000, type = TxType.INTEREST),
            ),
        )
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), UserData(), listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(30_000), plan.installments)                 // son ödemesi bu ay: 6/6 da bu ay ödenir
        // Ekstre geçen ay ödendiyse bu ayın yükü bitmemiş taksitlerdir: 6/6 bu aya taşınmaz
        val paid = st.copy(statementDate = LocalDate(2026, 11, 10), dueDate = LocalDate(2026, 11, 20))
        assertEquals(Money(10_000), BudgetPlanner.plan(LocalDate(2026, 12, 3), UserData(), listOf(paid), listOf(paid)) { m, _ -> m }.installments)
        assertEquals(Money(3_000), plan.flexibleSpent)
        assertEquals(Money(3_000), plan.spentByCategory[SpendCategory.FINANCE]) // kategori dökümü "kalan" ile tutarlı
    }

    @Test
    fun cardPaymentStatus() {
        val st = CardStatement(Bank.ENPARA, "4907", LocalDate(2026, 11, 10), LocalDate(2026, 11, 20), Money(100_000), Money(20_000), Money(0), transactions = emptyList())
        val pays = listOf(CardPayment("p", "ENPARA-4907", LocalDate(2026, 11, 10), Money(30_000), LocalDate(2026, 11, 15)))
        val s = st.paymentStatus(pays)
        assertEquals(Money(70_000), s.remaining)
        assertTrue(s.minimumCovered)
        assertTrue(!s.fullyPaid)
    }

    @Test
    fun csvImportDetectsColumnsAndRoundTrips() {
        val csv = "﻿Tarih;Açıklama;Tutar\n01.12.2026;MIGROS ANKARA;-1.234,56\n02.12.2026;\"KAFE; ODTU\";-45,00\n03.12.2026;MAAŞ ÖDEMESİ;30.000,00\nboş satır;;\n"
        val p = CsvImport.preview(csv, "Ziraat hesap", "9876")
        assertEquals(3, p.statement.transactions.size)
        assertEquals(1, p.skipped)
        assertEquals(Money(123_456), p.statement.transactions[0].amount)   // eksi harcama → artı borç
        assertEquals(TxType.PAYMENT, p.statement.transactions[2].type)
        assertEquals(Bank.OTHER, p.statement.bank)
        assertEquals("9876", p.statement.cardLast4)
        assertEquals(p.statement, StatementParsers.parse(p.normalized))
        assertEquals("Ziraat hesap", CsvStatementParser.cardName(p.normalized))
    }

    @Test
    fun csvAmountFormats() {
        assertEquals(Money(123_456), CsvImport.parseAmount("1.234,56"))
        assertEquals(Money(123_456), CsvImport.parseAmount("1,234.56"))
        assertEquals(Money(-4_500), CsvImport.parseAmount("45,00-"))
        assertEquals(Money(1_500), CsvImport.parseAmount("15 TL"))
        assertEquals(LocalDate(2026, 12, 1), CsvImport.parseDate("2026-12-01"))
    }
}

class ChargeCheckTest {
    private fun st(date: LocalDate, vararg tx: StatementTransaction) =
        CardStatement(Bank.ENPARA, "1", date, date, Money(0), Money(0), Money(0), transactions = tx.toList())

    @Test
    fun missingAndDoubleCharges() {
        val sub = Subscription("s", "Spotify", Money(5999), renewalAnchor = LocalDate(2026, 8, 5), matchText = "SPOTIFY")
        fun t(d: Int, m: Int) = StatementTransaction(LocalDate(2026, m, d), "SPOTIFY P1234", Money(5999), TxType.PURCHASE)
        val oct = st(LocalDate(2026, 10, 10), t(5, 10))
        assertEquals(ChargeCheck.Result.OK, ChargeCheck.check(sub, listOf(oct))!!.result)
        val novMissing = st(LocalDate(2026, 11, 10))
        assertEquals(ChargeCheck.Result.MISSING, ChargeCheck.check(sub, listOf(oct, novMissing))!!.result)
        val novDouble = st(LocalDate(2026, 11, 10), t(5, 11), t(6, 11))
        assertEquals(ChargeCheck.Result.DOUBLE, ChargeCheck.check(sub, listOf(oct, novDouble))!!.result)
        assertEquals(null, ChargeCheck.check(sub.copy(trialEnd = LocalDate(2026, 11, 1)), listOf(oct, novMissing)))
    }
}

class PayoffTest {
    @Test
    fun cashAdvanceAndSpendingSlowPayoff() {
        val plain = erp.core.analysis.PayoffSimulator.fixedPayment(Money(1_000_000), 3.25, Money(200_000))
        val withCash = erp.core.analysis.PayoffSimulator.fixedPayment(
            erp.core.analysis.PayoffSimulator.Debt(Money(700_000), 3.25, Money(300_000), 4.25), Money(200_000))
        val withSpend = erp.core.analysis.PayoffSimulator.fixedPayment(
            erp.core.analysis.PayoffSimulator.Debt(Money(1_000_000), 3.25, monthlySpend = Money(100_000)), Money(200_000))
        assertTrue(plain.paidOff && withCash.paidOff && withSpend.paidOff)
        assertTrue(withCash.totalInterest > plain.totalInterest)
        assertTrue(withSpend.months > plain.months)          // harcamaya devam edilirse borç daha geç kapanır
        assertTrue(withSpend.totalInterest > plain.totalInterest)
    }

    @Test
    fun ledgerSummaryText() {
        val d = LocalDate(2026, 11, 5)
        val b = Bill("b1", "Elektrik", BillType.ELECTRICITY, Money(30000), d, d, d, ME, participants = listOf(Participant(ME), Participant("p1")))
        val s = Settlement("s1", "p1", ME, Money(5000), d)
        val text = Ledger.summary("p1", "Ali", listOf(b), listOf(s), { "${it.minor / 100} TL" }, { it.toString() })
        assertTrue("senin payın 150 TL" in text, text)
        assertTrue("sen bana 50 TL" in text, text)
        assertTrue(text.endsWith("sen bana 100 TL borçlusun."), text)
    }
}
