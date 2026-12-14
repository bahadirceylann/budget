package erp.core

import erp.core.model.Bank
import erp.core.model.TxType
import erp.core.parse.StatementParsers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Gerçek ekstrelerin yapısını taklit eden, kişisel veri içermeyen örnek metinler. */
class ParserSnippetTest {
    private val enpara = """
        Kredi Kartı Ekstresi
        Ekstre tarihi 10/11/2026 Ad soyad Test Kullanıcı
        Ekstre borcu 1.150,00 TL Kart numarası 5269 11** **** 0000
        Minimum  deme tutarı 230,00 TL Kart limiti 10.000,00 TL
        Son  deme tarihi 20/11/2026 Kullanılabilir kart limiti 8.850,00 TL
        Bir nceki ekstre bakiyeniz 1.000,00 TL
        15/10/2026 deme - Enpara.com Cep 	ubesi - 1.000,00 TL
        19/10/2026 APPLE.COM/BILL  1.100,00 TL
        10/11/2026 Alıveri faizi  30,00 TL
        10/11/2026 Faizlerin KKDF’si*  10,00 TL
        Sayfa 1 / 2
        10/11/2026 Faiz ve 
        cretlerin BSMV'si*  10,00 TL
        Aylık %3,25 %4,25 %4,25 %3,55 %4,55
        Enpara Bank A.	.
    """.trimIndent()

    @Test fun enpara() {
        val st = StatementParsers.parse(enpara)
        assertEquals(Bank.ENPARA, st.bank)
        assertEquals("0000", st.cardLast4)
        assertEquals(5, st.transactions.size)
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        assertEquals(TxType.PAYMENT, st.transactions[0].type)
        assertEquals(3000L, st.interest.minor)
        assertEquals(2000L, st.taxes.minor)
        assertEquals(3.25, st.rates?.purchaseMonthly)
    }

    private val isbank = """
        Kart Numarası: 4543********0000
        Hesap Kesim Tarihi: 10.11.2026
        Son Ödeme Tarihi: 20.11.2026
        Hesap Özeti Borcu: 1.297,00 TL
        Ödenmesi Gereken Asgari Tutar: 259,40 TL
        Aylık %3,75 %4,25 %4,05 %4,55
        ********  BİR ÖNCEKİ HESAP ÖZETİ BAKİYENİZ *** 1.000,00
        11/10/2026 MARKET ANKARA TR 200,00 0,40
        15/10/2026 4229-0000000 HESAPTAN AKTARIM 4229 İNTERAKTİF -500,00
        17/10/2026 DOLAP.COM ISTANBUL TR 87,74 1/4 taksidi (350,94)
        23/10/2026 Ä°ADE/WWW.OBILET.COM -50,00
        25/10/2026 TAKSİDE POS-MAXİPUAN İLAVE:0,26 0,26
        30/10/2026 HELP.APP NİCOSİA CY ,99 USD SATIŞ 50,83
        10/11/2026 FAIZ TUTARI FZ:383.89 VR/FN:124.54 508,43
        Toplam Kart Limiti: 5.000,00 TL
        Toplam Kullanılabilir Kart Limiti: 3.703,00 TL
        isbank.com.tr
    """.trimIndent()

    @Test fun isbank() {
        val st = StatementParsers.parse(isbank)
        assertEquals(Bank.ISBANK, st.bank)
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        val tx = st.transactions
        assertEquals(TxType.PAYMENT, tx[1].type)
        assertEquals(4, tx[2].installment?.total)
        assertEquals(TxType.REFUND, tx[3].type)
        assertEquals("USD", tx[4].foreign?.currency)
        assertEquals(38389L, st.interest.minor)
        assertEquals(12454L, st.taxes.minor)
    }

    private val garanti = """
        Kart Numarası 5549 60** **** 0000
        Kart Limiti 10.000,00 TL
        Hesap Kesim Tarihi 10 Kasım 2026
        Son Ödeme Tarihi 20 Kasım 2026
        Dönem Borcunuz 1.569,03 TL
        Min. Ödeme Tutarı 313,80 TL
        İşlem Tarihi Dönem İçi İşlemler Kalan Borç / Taksit Bonus (TL) Tutar (TL)
        bosluk
        ÖNCEKİ DÖNEMDEN DEVİR EDİLEN TUTAR 1.000,00
        DÖNEM FAİZİ 100,00
        KKDF + BSMV 30,00
        15 Ekim 2026 ÖDEMENİZ İÇİN TEŞEKKÜR EDERİZ 500,00+
        BONUS PROGRAM ORTAKLARI'NDA YAPTIĞINIZ HARCAMALAR
        21 Ekim 2026 SUPERSTEP 624,85x4=2.499,40 1.Taksit 1,25 624,85
        06 Kasım 2026 IYZICO *AMAZON.COM.T 0,12- 241,90+
        BONUS PROGRAM ORTAKLARI DIŞI HARCAMALARINIZ - Bonus işyerlerini tercih edin, daha çok bonus kazanın!
        Süpermarket
        30 Ekim 2026 MARKET 387,05
        YURT DIŞI HARCAMALARINIZ
        05 Kasım 2026 WL *STEAM PURCHASE 3,28 USD 169,03
        Toplam 1,08 1.569,03
        Garanti BBVA
    """.trimIndent()

    @Test fun garanti() {
        val st = StatementParsers.parse(garanti)
        assertEquals(Bank.GARANTI, st.bank)
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        val tx = st.transactions
        assertEquals(TxType.INTEREST, tx[0].type)
        assertEquals(TxType.PAYMENT, tx[2].type)
        assertEquals(1, tx[3].installment?.current)
        assertEquals(4, tx[3].installment?.total)
        assertEquals(TxType.REFUND, tx[4].type)
        assertEquals("Süpermarket", tx[5].bankCategory)
        assertEquals("Yurt dışı", tx[6].bankCategory)
        assertEquals("USD", tx[6].foreign?.currency)
    }

    // ---- Antigravity 1.10: USD/EUR/GBP dışındaki dövizler yutulmasın
    @Test fun garantiOtherCurrencies() {
        val st = StatementParsers.parse(garanti.replace("3,28 USD", "3,28 CHF"))
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        assertEquals("CHF", st.transactions[6].foreign?.currency)
        val isb = StatementParsers.parse(isbank.replace(",99 USD SATIŞ", ",99 CHF SATIŞ"))
        assertEquals("CHF", isb.transactions[4].foreign?.currency)
    }

    // ---- Antigravity 1.10: İş Bankası faiz bölmede 1 kuruş yuvarlama farkı
    @Test fun isbankInterestSplitToleratesOneKurus() {
        val st = StatementParsers.parse(isbank.replace("VR/FN:124.54", "VR/FN:124.53"))
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        assertEquals(38389L, st.interest.minor)
        assertEquals(12454L, st.taxes.minor)
    }

    // ---- Antigravity 1.10 / Savant F8: Enpara'da üç satıra bölünen açıklama; tarihli satır birleştirilmez
    @Test fun enparaLostLettersAsCarriageReturnsDoNotSplitRows() {
        // PDF'te kaybolan harf bazen \r olarak çıkıyor ("GES B\rLG\r S\rSTEMLER"): satır bölünüp işlem kaybolmamalı
        val text = enpara.replace("Ekstre borcu 1.150,00", "Ekstre borcu 1.180,00")
            .replace("19/10/2026 APPLE.COM/BILL", "12/10/2026 GES B\rLG\r S\rSTEMLER\r  30,00 TL\n19/10/2026 APPLE.COM/BILL")
        val st = StatementParsers.parse(text)
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
        assertEquals("GES BLG SSTEMLER", st.transactions.first { it.amount.minor == 3000L && it.type == TxType.PURCHASE }.description)
    }

    @Test fun enparaThreeLineDescription() {
        val st = StatementParsers.parse(enpara.replace("10/11/2026 Faiz ve \ncretlerin BSMV'si*  10,00 TL", "10/11/2026 Faiz ve \ncretlerin\nBSMV'si*  10,00 TL"))
        assertEquals(5, st.transactions.size)
        assertTrue(st.reconciles, "hesaplanan ${st.computedDebt}")
    }

    @Test fun enparaDoesNotGlueTwoDatedLines() {
        val text = enpara.replace("19/10/2026 APPLE.COM/BILL  1.100,00 TL", "19/10/2026 Bilgi notu\n19/10/2026 APPLE.COM/BILL  1.100,00 TL")
        val st = StatementParsers.parse(text)
        assertEquals("APPLE.COM/BILL", st.transactions[1].description.trim())
    }
}
