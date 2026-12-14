package erp.core

import erp.core.model.Bank
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.parse.OcrText
import erp.core.parse.ScreenshotParser
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ekran görüntüsü okuyucusunun yanlış ya da eksik okuduğu durumlar.
 * Dökümler uydurmadır (işyerleri, tutarlar, kart numaraları gerçek değil).
 */
class ScreenshotRobustnessTest {
    private val today = LocalDate(2026, 12, 3) // Perşembe
    private fun dump(vararg rows: String) = OcrText.parseDump(rows.joinToString("\n"))
    private fun brief(t: StatementTransaction) = "${t.date}|${t.description}|${t.amount.minor}|${t.type}|" +
        (t.installment?.let { "${it.current}/${it.total}/${it.totalAmount.minor}" } ?: "")

    // Vision tarih, açıklama ve tutarı tek parça okuyabiliyor; binlik ayırıcısız tutar, iki haneli yıl
    private val singleLine = dump(
        "0.0400\t0.0800\t0.5000\t0.0200\tHesap kesim tarihi 26.11.2026",
        "0.6000\t0.0800\t0.3000\t0.0200\t3.000,00 TL",
        "0.0400\t0.2000\t0.9000\t0.0200\t28.11.2026 MARKET ZINCIRI 1234,56 TL",
        "0.0400\t0.2600\t0.9000\t0.0200\t27.11.2026 YAZILIM ABONELIGI (1.234,56 USD) 45.678,90 TL",
        "0.0400\t0.3200\t0.9000\t0.0200\t26.11.26 KITAPCI 99,90 TL",
    )

    @Test fun singleLineRowsKeepAmountAndDescription() {
        val r = ScreenshotParser.parse(singleLine, today)
        assertEquals(listOf(
            "2026-11-28|MARKET ZINCIRI|123456|PURCHASE|",
            "2026-11-27|YAZILIM ABONELIGI|4567890|PURCHASE|",
            "2026-11-26|KITAPCI|9990|PURCHASE|",
        ), r.transactions.map(::brief))
        assertEquals("1.234,56", r.transactions[1].foreign?.amount)
        assertEquals("USD", r.transactions[1].foreign?.currency)
    }

    @Test fun futureDatesAreNotTransactions() {
        val r = ScreenshotParser.parse(dump(
            "0.0400\t0.2000\t0.9000\t0.0200\t22.12.2026 Son ödeme 500,00 TL",
            "0.0400\t0.2600\t0.9000\t0.0200\t01.12.2026 KAFE 50,00 TL",
        ), today)
        assertEquals(listOf("2026-12-01|KAFE|5000|PURCHASE|"), r.transactions.map(::brief))
    }

    // İş Bankası düzeni; tutarın üstünde puan satırı ve Türkçe biçimli taksit toplamı
    @Test fun rewardAndInstallmentTotalAreNotTheAmount() {
        val r = ScreenshotParser.parse(dump(
            "0.0500\t0.3400\t0.0470\t0.0145\t20",
            "0.0470\t0.3610\t0.0570\t0.0131\tKas",
            "0.0350\t0.3800\t0.0790\t0.0131\t12:00",
            "0.2000\t0.3400\t0.6500\t0.0220\tElektronikci(2/4 TK) 1.600,00 TL",
            "0.1500\t0.3650\t0.4000\t0.0190\tKazanılan Bonus: 2,50 TL",
            "0.1500\t0.3880\t0.2500\t0.0200\t-400,00 TL (2/4)",
        ), today)
        assertEquals(listOf("2026-11-20|Elektronikci|40000|PURCHASE|2/4/160000"), r.transactions.map(::brief))
    }

    // Tarih başlığı altında birden çok hareket ("Bugün", "Dün", "1 Aralık Salı"), ₺ işareti, maskeli kart numarası
    private val grouped = dump(
        "0.0400\t0.0600\t0.5000\t0.0200\tKart Hareketleri",
        "0.0400\t0.1000\t0.4000\t0.0180\tAkbank Axess",
        "0.0400\t0.1300\t0.4000\t0.0180\t•••• •••• •••• 4321",
        "0.0400\t0.2000\t0.3000\t0.0200\tBugün",
        "0.0400\t0.2400\t0.4500\t0.0200\tKAHVE DUKKANI",
        "0.7000\t0.2400\t0.2500\t0.0200\t-85,00 ₺",
        "0.0400\t0.2650\t0.2000\t0.0160\t09:15",
        "0.0400\t0.3000\t0.4500\t0.0200\tONLINE MAGAZA",
        "0.7000\t0.3000\t0.2500\t0.0200\t₺1.250,00",
        "0.0400\t0.3800\t0.3000\t0.0200\tDün",
        "0.0400\t0.4200\t0.4500\t0.0200\tECZANE İADE",
        "0.7000\t0.4200\t0.2500\t0.0200\t+40,00 ₺",
        "0.0400\t0.5000\t0.4000\t0.0200\t1 Aralık Salı",
        "0.0400\t0.5400\t0.4500\t0.0200\tSUPERMARKET",
        "0.7000\t0.5400\t0.2500\t0.0200\t-310,75 TL",
        "0.0400\t0.5650\t0.2000\t0.0160\t18:40",
        "0.1000\t0.9400\t0.2000\t0.0160\tAna Sayfa",
        "0.5000\t0.9400\t0.2000\t0.0160\tKartlarım",
    )

    @Test fun readsRowsUnderDateHeaders() {
        val r = ScreenshotParser.parse(grouped, today)
        assertEquals(listOf(
            "2026-12-03|KAHVE DUKKANI|8500|PURCHASE|",
            "2026-12-03|ONLINE MAGAZA|125000|PURCHASE|",
            "2026-12-02|ECZANE İADE|-4000|REFUND|",
            "2026-12-01|SUPERMARKET|31075|PURCHASE|",
        ), r.transactions.map(::brief))
        assertEquals("4321", r.cardLast4)
    }

    // Gerçek bir Vision dökümü (karanlık mod, iPhone Yansıtma): dar sütunda "TL" alt satıra kayıyor,
    // tarih başlığının yanında günün toplamı var. Kart numarası ve tutarlar değiştirildi.
    private val darkWrapped = dump(
        "0.6392\t0.4841\t0.2278\t0.0173\tÖdeme + iade",
        "0.5443\t0.5245\t0.3354\t0.0259\t21.000,00 TL",
        "0.1139\t0.7579\t0.2405\t0.0173\t5 Aralik 2026",
        "0.2025\t0.8098\t0.3608\t0.0202\tDijital & Abonelik",
        "0.1899\t0.8357\t0.3924\t0.0173\tİş Bankası •1234 • güncel",
        "0.2152\t0.8703\t0.3165\t0.0173\t2 Dijital & abonelik",
        "0.2025\t0.9193\t0.1582\t0.0173\tMarket",
        "0.1899\t0.9452\t0.3987\t0.0173\tİş Bankası •1234 • güncel",
        "0.6709\t0.7579\t0.2215\t0.0173\t250,00 TL",
        "0.7084\t0.8033\t0.1907\t0.0245\t120,00",
        "0.8418\t0.8329\t0.0570\t0.0173\tTL",
        "0.7088\t0.9134\t0.1901\t0.0234\t130,00",
        "0.8418\t0.9424\t0.0570\t0.0173\tTL",
    )

    @Test fun wrappedCurrencyAndDailyTotalHeader() {
        val r = ScreenshotParser.parse(darkWrapped, LocalDate(2026, 12, 5))
        assertEquals(listOf("2026-12-05|12000", "2026-12-05|13000"), r.transactions.map { "${it.date}|${it.amount.minor}" })
        assertEquals(listOf("Dijital & Abonelik", "Market"), r.transactions.map { it.description.substringBefore(" İş") })
    }

    @Test fun genericTitlesDoNotPickTheWrongBank() {
        // "Kart Hareketleri" İş Bankası'na özgü değil; başka banka adı görünüyorsa tahmin yapılmaz
        assertNull(ScreenshotParser.parse(grouped, today).bank)
        assertNull(ScreenshotParser.detectBank(dump("0.1\t0.1\t0.3\t0.02\tDenizBank", "0.1\t0.2\t0.3\t0.02\tBONUS")))
        assertEquals(Bank.ISBANK, ScreenshotParser.detectBank(dump("0.1\t0.1\t0.3\t0.02\tKart Hareketleri")))
        assertEquals(Bank.GARANTI, ScreenshotParser.detectBank(dump("0.1\t0.1\t0.3\t0.02\tBONUS")))
    }

    // 2.14: harcamayı işaretsiz, iade ve ödemeyi "-" ile gösteren banka
    private fun rows(vararg r: Pair<String, String>) = dump(
        "0.0400\t0.2000\t0.3000\t0.0200\tBugün",
        *r.mapIndexed { i, (d, a) ->
            val y = "0." + (2400 + i * 600).toString().padStart(4, '0')
            listOf("0.0400\t$y\t0.4500\t0.0200\t$d", "0.7000\t$y\t0.2500\t0.0200\t$a")
        }.flatten().toTypedArray(),
    )

    @Test fun minusMarksCreditsWhenPurchasesAreUnsigned() {
        val r = ScreenshotParser.parse(rows(
            "KAHVE DUKKANI" to "85,00 TL",
            "MARKET" to "310,75 TL",
            "ECZANE" to "45,00 TL",
            "MAGAZA" to "-40,00 TL",
            "KART ODEMESI TESEKKURLER" to "-1.000,00 TL",
        ), today)
        assertEquals(listOf(
            "2026-12-03|KAHVE DUKKANI|8500|PURCHASE|",
            "2026-12-03|MARKET|31075|PURCHASE|",
            "2026-12-03|ECZANE|4500|PURCHASE|",
            "2026-12-03|MAGAZA|-4000|REFUND|",
            "2026-12-03|KART ODEMESI TESEKKURLER|-100000|PAYMENT|",
        ), r.transactions.map(::brief))
    }

    @Test fun minusRefundOnItsOwnIsNotAPurchase() {
        val r = ScreenshotParser.parse(rows("ECZANE İADE" to "-40,00 TL"), today)
        assertEquals(listOf("2026-12-03|ECZANE İADE|-4000|REFUND|"), r.transactions.map(::brief))
    }

    @Test fun allMinusScreenStillMeansPurchases() {
        // Harcamayı "-" gösteren banka: yalnızca eksi tutarlar varsa hepsi harcamadır
        val r = ScreenshotParser.parse(rows("KAHVE DUKKANI" to "-85,00 TL", "MARKET" to "-310,75 TL"), today)
        assertEquals(listOf(8500L, 31075L), r.transactions.map { it.amount.minor })
    }

    // Harcamaları işaretsiz, kart ödemesini eksi gösteren banka; bir harcama + bir ödemede (1'e 1) ödeme harcama sayılmasın
    @Test fun cardPaymentWithMinusIsACreditEvenInATie() {
        val r = ScreenshotParser.parse(dump(
            "0.0400\t0.2000\t0.9000\t0.0200\t28.11.2026 KAFE 85,00 TL",
            "0.0400\t0.2600\t0.9000\t0.0200\t27.11.2026 KART ODEMESI -1.000,00 TL",
        ), today)
        assertEquals(listOf("2026-11-28|KAFE|8500|PURCHASE|", "2026-11-27|KART ODEMESI|-100000|PAYMENT|"), r.transactions.map(::brief))
    }

    // Savant F7: harcamayı "-" gösteren bankada OCR birkaç işareti kaçırınca eksi harcamalar iade sayılmasın
    @Test fun minusPurchasesStayPurchasesWhenSignsWereMissed() {
        val r = ScreenshotParser.parse(dump(
            "0.0400\t0.2000\t0.9000\t0.0200\t28.11.2026 KAFE 85,00 TL",
            "0.0400\t0.2600\t0.9000\t0.0200\t27.11.2026 MARKET 310,75 TL",
            "0.0400\t0.3200\t0.9000\t0.0200\t27.11.2026 ECZANE 120,00 TL",
            "0.0400\t0.3800\t0.9000\t0.0200\t26.11.2026 BENZIN -1.500,00 TL",
            "0.0400\t0.4400\t0.9000\t0.0200\t25.11.2026 RESTORAN -640,00 TL",
        ), today)
        assertTrue(r.transactions.all { it.type == TxType.PURCHASE && !it.amount.isNegative }, r.transactions.map(::brief).toString())
    }
}
