package erp.core

import erp.core.model.Bank
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.parse.LiveImport
import erp.core.parse.OcrText
import erp.core.parse.ScreenshotParser
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Banka uygulaması ekran görüntülerinin Vision dökümleri (işyerleri, tutarlar ve kart numarası uydurmadır). */
class ScreenshotParserTest {
    private val today = LocalDate(2026, 12, 3)
    private fun dump(vararg rows: String) = OcrText.parseDump(rows.joinToString("\n"))

    // İş Bankası "Kart Hareketleri": alt alta gün / ay / saat, tutar açıklamanın altında
    private val isbank = dump(
        "0.1506\t0.0784\t0.3341\t0.0219\tKart Hareketleri",
        "0.0377\t0.1948\t0.3805\t0.0203\tDönem Içi Harcamalar",
        "0.6913\t0.2031\t0.2715\t0.0245\t-12.345,67 TL",
        "0.0377\t0.2892\t0.2893\t0.0203\tGERÇEKLEŞEN",
        "0.0503\t0.3416\t0.0472\t0.0145\t24",
        "0.0472\t0.3619\t0.0566\t0.0131\tKas",
        "0.0346\t0.3808\t0.0786\t0.0131\t17:01",
        "0.1414\t0.3705\t0.1857\t0.0221\t-40,00 TL",
        "0.2013\t0.3474\t0.5818\t0.0176\tKitapci.Com Istanbul TR - 17:01",
        "0.0597\t0.4506\t0.0440\t0.0160\t19",
        "0.0535\t0.4724\t0.0566\t0.0131\tKas",
        "0.0376\t0.4911\t0.0851\t0.0134\t20:26",
        "0.2075\t0.4345\t0.6321\t0.0205\tOdeme/Aracisi/Market Istanbul",
        "0.2075\t0.4578\t0.1887\t0.0162\tTR - 20:26",
        "0.1445\t0.4822\t0.1796\t0.0197\t-19,90 TL",
        "0.1415\t0.5085\t0.4057\t0.0191\tKazanılan MaxiPuan: 0,01",
        "0.0597\t0.6846\t0.0409\t0.0145\t17",
        "0.0503\t0.7064\t0.0597\t0.0131\tKas",
        "0.0346\t0.7252\t0.0850\t0.0132\t23:59",
        "0.2073\t0.6756\t0.6545\t0.0224\tGiyim.Com Istanb(2/4 TK) 400.00 TL",
        "0.2013\t0.7005\t0.1352\t0.0175\t- 23:59",
        // Vision eksi işaretini kaçırabiliyor: işaretsiz tutar harcama sayılır
        "0.1599\t0.7253\t0.2495\t0.0208\t100,00 TL (2/4)",
        "0.1225\t0.9415\t0.1669\t0.0166\tAna Sayfa",
    )

    // Enpara "Son işlemlerim": tarih ve tutar aynı satırda, açıklama altında
    private val enpara = dump(
        "0.3581\t0.0792\t0.2836\t0.0246\tSon işlemlerim",
        "0.0251\t0.1394\t0.2014\t0.0192\t03/12/2026",
        "0.0252\t0.1628\t0.6950\t0.0189\tKredi kartı - Yemek Sepeti ISTANBUL TR",
        "0.7766\t0.1393\t0.1857\t0.0208\t-120,50 TL",
        "0.0252\t0.2035\t0.2484\t0.0190\t03/12/2026 ›)))",
        "0.0252\t0.2265\t0.5943\t0.0206\tKredi kartı - KAHVECI ANKARA TR",
        "0.7954\t0.2032\t0.1670\t0.0210\t-30,00 TL",
        "0.0251\t0.3297\t0.2046\t0.0222\t02/12/2026",
        "0.0220\t0.3530\t0.7075\t0.0265\tKredi kartı - EXAMPLE, INC (10,00 USD]",
        "0.7704\t0.3298\t0.1920\t0.0235\t-400,00 TL",
        "0.0252\t0.3939\t0.2484\t0.0203\t02/12/2026 ›)",
        "0.0252\t0.4170\t0.4088\t0.0220\tKredikartı- KAHVECI",
        "0.7953\t0.3934\t0.1673\t0.0242\t-30,00 TL",
        "0.0250\t0.6508\t0.2047\t0.0196\t02/12/2026",
        "0.0246\t0.6711\t0.5013\t0.0275\tKredi kartı - İşlem Ücreti BSMV",
        "0.8145\t0.6483\t0.1478\t0.0247\t-1,50 TL",
    )

    // Garanti BBVA "Dönem İçi": gün / ay / yıl, üstte banka kategorisi, altta işyeri
    private val garanti = dump(
        "0.3585\t0.0858\t0.3176\t0.0203\tBONUS",
        "0.3145\t0.1323\t0.3679\t0.0189\t5549 **** **** 1234",
        "0.0723\t0.2674\t0.3365\t0.0191\tEkstre Kesim Tarihi",
        "0.6697\t0.2657\t0.2581\t0.0209\t11 Aralık 2026",
        "0.0377\t0.3634\t0.4843\t0.0262\tGerçekleşen Hareketler",
        "0.0755\t0.4128\t0.0660\t0.0247\t21",
        "0.0849\t0.4390\t0.0503\t0.0116\tKas",
        "0.0818\t0.4477\t0.0597\t0.0131\t2026",
        "0.1761\t0.4113\t0.4340\t0.0262\tGiyim / Aksesuar (lade)",
        "0.6193\t0.4124\t0.2362\t0.0255\t+250,00 TL",
        "0.1792\t0.4491\t0.2233\t0.0203\tAYAKKABICI",
        "0.7484\t0.4505\t0.1071\t0.0205\t(2/4)",
        "0.0755\t0.6032\t0.0692\t0.0247\t13",
        "0.0879\t0.6292\t0.0443\t0.0105\tKas",
        "0.0818\t0.6381\t0.0566\t0.0102\t2026",
        "0.1790\t0.6012\t0.2520\t0.0229\tKart Ödemesi",
        "0.1761\t0.6380\t0.3113\t0.0235\tCep Şube Ödeme",
        "0.5942\t0.6014\t0.2581\t0.0253\t+1.000,00 TL",
        "0.0755\t0.6977\t0.0692\t0.0233\t12",
        "0.0881\t0.7238\t0.0472\t0.0102\tKas",
        "0.0818\t0.7326\t0.0597\t0.0116\t2026",
        "0.1789\t0.6982\t0.2272\t0.0222\tYeme / İçme",
        "0.1792\t0.7355\t0.4623\t0.0189\tKAFETERYA",
        "0.6697\t0.7003\t0.1827\t0.0195\t-45,00 TL",
        "0.0786\t0.7922\t0.0660\t0.0247\t12",
        "0.0912\t0.8183\t0.0440\t0.0087\tKas",
        "0.0818\t0.8285\t0.0597\t0.0102\t2026",
        "0.1791\t0.7947\t0.2267\t0.0197\tYeme / Içme",
        "0.1792\t0.8299\t0.4591\t0.0189\tKAFETERYA",
        "0.6698\t0.7950\t0.1825\t0.0191\t-45,00 TL",
    )

    private fun brief(t: StatementTransaction) = "${t.date}|${t.description}|${t.amount.minor}|${t.type}|" +
        (t.installment?.let { "${it.current}/${it.total}/${it.totalAmount.minor}" } ?: "")

    @Test fun readsIsBankLayout() {
        val r = ScreenshotParser.parse(isbank, today)
        assertEquals(Bank.ISBANK, r.bank)
        assertEquals(listOf(
            "2026-11-24|Kitapci.Com Istanbul TR|4000|PURCHASE|",
            "2026-11-19|Odeme/Aracisi/Market Istanbul TR|1990|PURCHASE|",
            "2026-11-17|Giyim.Com Istanb|10000|PURCHASE|2/4/40000",
        ), r.transactions.map(::brief))
    }

    @Test fun readsEnparaLayout() {
        val r = ScreenshotParser.parse(enpara, today)
        assertEquals(Bank.ENPARA, r.bank)
        assertEquals(listOf(
            "2026-12-03|Yemek Sepeti ISTANBUL TR|12050|PURCHASE|",
            "2026-12-03|KAHVECI ANKARA TR|3000|PURCHASE|",
            "2026-12-02|EXAMPLE, INC|40000|PURCHASE|",
            "2026-12-02|KAHVECI|3000|PURCHASE|",
            "2026-12-02|İşlem Ücreti BSMV|150|TAX|",
        ), r.transactions.map(::brief))
        assertEquals("USD", r.transactions[2].foreign?.currency)
    }

    @Test fun readsGarantiLayout() {
        val r = ScreenshotParser.parse(garanti, today)
        assertEquals(Bank.GARANTI, r.bank)
        assertEquals("1234", r.cardLast4)
        assertEquals(listOf(
            "2026-11-21|AYAKKABICI|-25000|REFUND|2/4/100000",
            "2026-11-13|Kart Ödemesi Cep Şube Ödeme|-100000|PAYMENT|",
            "2026-11-12|KAFETERYA|4500|PURCHASE|",
            "2026-11-12|KAFETERYA|4500|PURCHASE|",
        ), r.transactions.map(::brief))
        assertEquals("Giyim / Aksesuar", r.transactions[0].bankCategory)
    }

    @Test fun yearlessDatesNeverLandInTheFuture() {
        val r = ScreenshotParser.parse(isbank, LocalDate(2027, 1, 5))
        assertEquals(LocalDate(2026, 11, 24), r.transactions.first().date)
    }

    @Test fun overlappingScreenshotsAndKnownRowsAreNotAddedTwice() {
        val txs = ScreenshotParser.parse(garanti, today).transactions
        // İkinci görüntü ilkinin son iki satırını tekrar gösteriyor; aynı gün iki eş işlem korunur
        val combined = LiveImport.combine(listOf(txs, txs.takeLast(2)))
        assertEquals(4, combined.size)
        val plan = LiveImport.plan(combined, cutoff = LocalDate(2026, 11, 12), existing = listOf(txs[1]))
        assertEquals(
            listOf(LiveImport.Status.NEW, LiveImport.Status.DUPLICATE, LiveImport.Status.IN_STATEMENT, LiveImport.Status.IN_STATEMENT),
            plan.map { it.status },
        )
    }

    @Test fun liveTransactionsRoundTripThroughStorage() {
        val txs = ScreenshotParser.parse(garanti, today).transactions
        val text = erp.core.io.CsvStatementParser.writeLive("Bonus · güncel", "1234", "GARANTI-1234", txs)
        val st = erp.core.parse.StatementParsers.parse(text)
        assertEquals("GARANTI-1234", st.liveOf)
        assertEquals(Bank.OTHER, st.bank)
        assertEquals(txs.sortedBy { it.date }.map(::brief), st.transactions.map(::brief))
        assertEquals(Money(-25000), st.transactions.last().amount)
    }
}
