package erp.core

import erp.core.budget.*
import erp.core.io.CsvImport
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Claude denetim raporu Faz 1: 1.1 abonelik eşleşmesi, 1.2–1.4 CSV içe aktarma. */
class ClaudeAuditPhase1Test {
    private fun tx(desc: String, amount: Long) = StatementTransaction(LocalDate(2026, 12, 2), desc, Money(amount), TxType.PURCHASE)

    @Test
    fun brandPurchasesAreNotHiddenBySubscriptionFirstWord() {
        val st = CardStatement(
            Bank.GARANTI, "1234", LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), Money(0), Money(0), Money(0),
            transactions = listOf(
                tx("AMAZON MKTPLACE TR", 400_000),        // sıradan alışveriş: bütçeden düşmeli
                tx("AMAZON PRIME UYELIK", 3_900),          // aboneliğin tam adı: sabit giderde
                tx("APPLE.COM/BILL", 3_999),               // ilk kelime + abonelik tutarı: sabit giderde
                tx("APPLE STORE AKASYA", 5_000_000),       // ilk kelime ama tutar çok farklı: bütçeden düşmeli
                tx("GOOGLE *YouTube Member", 7_999),       // ilk kelime (YOUTUBE) + tutar
            ),
        )
        val data = UserData(
            incomes = listOf(Income("i", "Maaş", Money(10_000_000), 15)),
            subscriptions = listOf(
                Subscription("a", "Amazon Prime", Money(3_900), renewalAnchor = LocalDate(2026, 11, 2)),
                Subscription("m", "Apple Music", Money(3_999), renewalAnchor = LocalDate(2026, 11, 2)),
                Subscription("y", "YouTube Premium", Money(7_999), renewalAnchor = LocalDate(2026, 11, 2)),
            ),
        )
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, listOf(st), listOf(st)) { m, _ -> m }
        assertEquals(Money(400_000 + 5_000_000), plan.flexibleSpent)
    }

    @Test
    fun transactionDateHeaderIsNotTakenAsDescription() {
        val csv = "İşlem Tarihi;Açıklama;Tutar;Bakiye\n01.12.2026;MIGROS ANKARA;-150,00;1000,00\n02.12.2026;SHELL;-900,00;100,00\n"
        val p = CsvImport.preview(csv, "Hesap", "")
        assertEquals(listOf("MIGROS ANKARA", "SHELL"), p.statement.transactions.map { it.description })

        val csv2 = "İşlem Tarihi;İşlem;Tutar\n01.12.2026;MIGROS ANKARA;150,00\n"
        assertEquals("MIGROS ANKARA", CsvImport.preview(csv2, "Kart", "").statement.transactions.single().description)
    }

    @Test
    fun creditsInDebitCreditExportsAreIncomeNotRefunds() {
        val csv = "Tarih;Açıklama;Borç;Alacak\n01.12.2026;MIGROS;150,00;\n02.12.2026;MAAS ODEMESI;;60.000,00\n03.12.2026;IADE ZARA;;200,00\n"
        val types = CsvImport.preview(csv, "Hesap", "").statement.transactions.associate { it.description to it.type }
        assertEquals(TxType.PURCHASE, types["MIGROS"])
        assertEquals(TxType.PAYMENT, types["MAAS ODEMESI"])
        assertEquals(TxType.REFUND, types["IADE ZARA"])
    }

    @Test
    fun exportsWithoutLast4DoNotShareACardKey() {
        val csv = "Tarih;Açıklama;Tutar\n01.12.2026;MIGROS;150,00\n"
        val a = CsvImport.preview(csv, "Vadesiz hesap", "").statement
        val b = CsvImport.preview(csv, "Bonus kart", "").statement
        assertNotEquals(a.storageKey(), b.storageKey())
        assertNotEquals(a.cardKey(), b.cardKey())
        // Aynı ad her seferinde aynı anahtarı verir: aynı hesabın yeni dökümü eskisiyle eşleşir
        assertEquals(a.cardKey(), CsvImport.preview(csv, "Vadesiz hesap", "").statement.cardKey())
        // Girilen son 4 hane olduğu gibi kullanılır
        assertEquals("1234", CsvImport.preview(csv, "Kart", "1234").statement.cardLast4)
    }
}
