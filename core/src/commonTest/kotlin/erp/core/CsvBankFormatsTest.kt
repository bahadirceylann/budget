package erp.core

import erp.core.io.CsvImport
import erp.core.model.Money
import erp.core.model.TxType
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Denetim raporu 6.5: bankaların internet şubesi dökümlerine benzeyen düzenler. Her örnek için beklenen
 * (tarih, açıklama, tutar, tür) listesi; harcama artı (borç artışı), para girişi eksi.
 */
class CsvBankFormatsTest {
    private data class Row(val date: LocalDate, val desc: String, val amount: Long, val type: TxType = TxType.PURCHASE)

    private fun d(day: Int, month: Int = 12) = LocalDate(2026, month, day)

    private fun check(name: String, csv: String, vararg expected: Row) {
        val txs = CsvImport.preview(csv, name, "").statement.transactions
        assertEquals(expected.toList(), txs.map { Row(it.date, it.description, it.amount.minor, it.type) }.sortedBy { it.date }, name)
    }

    @Test
    fun accountExportWithBalanceAndNegativeSpending() = check(
        "Vadesiz (bakiye sütunlu)",
        "Tarih;Açıklama;Tutar;Bakiye\n" +
            "01.12.2026;MIGROS ANKARA;-150,00;9.850,00\n" +
            "02.12.2026;MAAS ODEMESI;45.000,00;54.850,00\n" +
            "03.12.2026;SHELL;-1.250,50;53.599,50\n",
        Row(d(1), "MIGROS ANKARA", 15_000),
        Row(d(2), "MAAS ODEMESI", -4_500_000, TxType.PAYMENT),
        Row(d(3), "SHELL", 125_050),
    )

    @Test
    fun cardExportWithPositiveSpendingAndRefund() = check(
        "Kredi kartı",
        "İşlem Tarihi;İşlem;Tutar\n" +
            "01.12.2026;A101 MARKET;320,40\n" +
            "04.12.2026;IADE ZARA;-200,00\n",
        Row(d(1), "A101 MARKET", 32_040),
        Row(d(4), "IADE ZARA", -20_000, TxType.REFUND),
    )

    @Test
    fun debitCreditColumnsWithBalance() = check(
        "Borç / alacak",
        "Tarih;Açıklama;Borç;Alacak;Bakiye\n" +
            "01.12.2026;FATURA ODEME ENERJISA;850,00;;1.000,00\n" +
            "02.12.2026;GELEN HAVALE AYSE;;2.500,00;3.500,00\n",
        Row(d(1), "FATURA ODEME ENERJISA", 85_000),
        Row(d(2), "GELEN HAVALE AYSE", -250_000, TxType.PAYMENT),
    )

    @Test
    fun commaSeparatedQuotedFieldsWithBom() = check(
        "Virgüllü",
        "﻿Date,Description,Amount\n" +
            "2026-12-01,\"STARBUCKS, KIZILAY\",85.50\n" +
            "2026-12-02,NETFLIX.COM,229.99\n",
        Row(d(1), "STARBUCKS, KIZILAY", 8_550),
        Row(d(2), "NETFLIX.COM", 22_999),
    )

    @Test
    fun tabSeparatedWithTimeInDateAndTrailingMinus() = check(
        "Sekmeli",
        "Tarih\tAçıklama\tTutar\n" +
            "01.12.2026 14:32\tPTT KARGO\t45,00-\n" +
            "02.12.2026 09:05\tTRENDYOL\t1.299,00-\n" +
            "05.12.2026 10:00\tFAIZ GELIRI\t12,00\n",
        Row(d(1), "PTT KARGO", 4_500),
        Row(d(2), "TRENDYOL", 129_900),
        Row(d(5), "FAIZ GELIRI", -1_200, TxType.PAYMENT),
    )

    @Test
    fun usMonthFirstDatesAreDetected() = check(
        "ABD",
        "Date;Description;Amount\n" +
            "12/01/2026;AMAZON;10,00\n" +
            "12/15/2026;APPLE.COM/BILL;5,00\n",
        Row(d(1), "AMAZON", 1_000),
        Row(d(15), "APPLE.COM/BILL", 500),
    )

    @Test
    fun headerlessExportUsesColumnShapes() = check(
        "Başlıksız",
        "01.12.2026;BIM BIRLESIK MAGAZALAR;75,25\n" +
            "02.12.2026;ISTANBULKART DOLUM;100,00\n",
        Row(d(1), "BIM BIRLESIK MAGAZALAR", 7_525),
        Row(d(2), "ISTANBULKART DOLUM", 10_000),
    )

    @Test
    fun blankAndBrokenRowsAreSkippedAndCounted() {
        val csv = "Tarih;Açıklama;Tutar\n" +
            "01.12.2026;MIGROS;100,00\n" +
            "\n" +
            "Toplam;;100,00\n" +
            "99.99.2026;BOZUK TARIH;10,00\n" +
            "03.12.2026;SIFIR;0,00\n"
        val p = CsvImport.preview(csv, "Kart", "")
        assertEquals(listOf("MIGROS"), p.statement.transactions.map { it.description })
        assertTrue(p.skipped >= 3, "atlanan: ${p.skipped}")
    }

    @Test
    fun englishThousandsAndTurkishDecimalsAgree() {
        assertEquals(Money(1_234_567), CsvImport.parseAmount("12.345,67"))
        assertEquals(Money(1_234_567), CsvImport.parseAmount("12,345.67"))
        assertEquals(Money(-1_234_567), CsvImport.parseAmount("-12.345,67 TL"))
        assertEquals(Money(1_200_000), CsvImport.parseAmount("12,000"))
    }
}
