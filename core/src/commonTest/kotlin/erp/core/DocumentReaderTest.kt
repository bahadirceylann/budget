package erp.core

import erp.core.io.CsvImport
import erp.core.io.Spreadsheet
import erp.core.io.TextDecode
import erp.core.model.Bank
import erp.core.model.Money
import erp.core.model.TxType
import erp.core.parse.DocumentReader
import erp.core.parse.DocumentReader.Outcome
import erp.core.parse.GenericRows
import erp.core.parse.StatementParsers
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Genel belge okuyucusu: yeni banka düzenleri, ara dökümler, tanınmayan bankalar ve tablo biçimleri. */
class DocumentReaderTest {
    private val today = LocalDate(2026, 12, 13)

    /** İş Bankası'nın 2026 düzeni: başlıkta gg/aa/yyyy, işlemlerde gg.aa.yyyy, İngilizce tutar ve sonda işaret. */
    private val isbankNew = """
        KREDİ KARTI HESAP ÖZETİ
        Kart Numarası: 4543 **** **** 1234
        MAXIMUM VISA KLASİK KREDİ
        Hesap Kesim Tarihi: 10/12/2026
        Son Ödeme Tarihi: 21/12/2026
        Hesap Özeti Borcu: 2,345.90 TL
        Ödenmesi Gereken Asgari Tutar: 469.18 TL
        Devir Bakiyesi: -1,500.00
        Bir Sonraki Hesap Kesim Tarihi: 10/01/2027
        Bir Sonraki Son Ödeme Tarihi: 20/01/2027
        İŞLEM TARİHİ AÇIKLAMA TUTAR
        17.11.2026 PAYTR/MAGAZA (3/3 TK) 1,101.58 TL 367.20-
        11.11.2026 2. LİMİT AŞIMI
        15.11.2026 HESAPTAN AKTARIM 4229 İNTERAKTİF 1,000.00+
        17.11.2026 0620141 ANKARA SU VE KA FAT.Ã?DE 859.76-
        19.11.2026 HEPSIPAY ISTANBUL TR KAZANILAN MAXİPUAN:0,01 69.90-
        10.12.2026 FAIZ TUTARI FZ:420.00 VR/FN:126.00 546.00-
         10.12.2026 KREDİ KARTI YILLIK ÜCRETİ BSMV'Sİ 3.04-
        www.isbank.com.tr
    """.trimIndent()

    @Test fun isbankNewLayoutReconciles() {
        val st = StatementParsers.parse(isbankNew)
        assertEquals(Bank.ISBANK, st.bank)
        assertEquals("1234", st.cardLast4)
        assertEquals(LocalDate(2026, 12, 10), st.statementDate)
        assertEquals(LocalDate(2027, 1, 10), st.nextStatementDate)
        assertEquals(Money.parseTr("1.500,00"), st.previousBalance)
        assertTrue(st.reconciles, "${st.computedDebt} ≠ ${st.totalDebt}")
        val inst = st.transactions.first { it.installment != null }
        assertEquals("PAYTR/MAGAZA", inst.description)
        val i = kotlin.test.assertNotNull(inst.installment)
        assertEquals(3, i.total)
        assertEquals(Money.parseTr("1.101,58"), i.totalAmount)
        assertEquals(TxType.PAYMENT, st.transactions.first { it.amount.isNegative }.type)
        assertTrue(st.transactions.any { it.description.endsWith("FAT.ÖDE") })
        assertEquals(Money.parseTr("0,01"), st.transactions.first { it.description.startsWith("HEPSIPAY") }.reward)
        assertEquals(Money.parseTr("420,00"), st.interest)
    }

    @Test fun garantiInterimGoesToRecentTransactions() {
        val text = """
            T. Garanti Bankası A.Ş.
            Kredi kartınıza ait açık provizyon ve dönem içi işlem bilgileriniz aşağıda listelenmektedir.
            KART TİPİ KART NO Dönemiçi İşlemler - TL HESAP KESİM SON ÖDEME
            BONUS TRINK 5549 **** **** 8022 0,00 TL 11.12.2026 21.12.2026
            Açık Provizyon İşlemler - TL
            Tarih İşlem Etiket Bonus Tutar (TL)
            12/12/2026 MARKET GIDA ANKARA -501,26
            Toplam Açık Provizyon Tutarı : 501,26 TL
            Dönemiçi İşlemler - TL
            Tarih İşlem Etiket Bonus Tutar (TL)
            12/12/2026 SUPERSTEP (3/4) İSTANBUL Giyim /
            Aksesuar 624,85
            12/12/2026 SUPERSTEP (3/4) İSTANBUL Giyim /
            Aksesuar -624,85
            Toplam TL Harcama Tutarı : 0,00 TL
        """.trimIndent()
        val r = assertIs<Outcome.Recent>(DocumentReader.fromPdfTexts(listOf(text), today)).results.single()
        assertEquals(Bank.GARANTI, r.bank)
        assertEquals("8022", r.cardLast4)
        assertEquals(3, r.transactions.size)
        // Açık provizyon eksi yazılır ama bekleyen harcamadır
        assertEquals(Money.parseTr("501,26"), r.transactions[0].amount)
        assertEquals("Giyim / Aksesuar", r.transactions[1].bankCategory)
        assertEquals("SUPERSTEP İSTANBUL", r.transactions[1].description)
        assertEquals(TxType.REFUND, r.transactions[2].type)
    }

    @Test fun balanceSummaryExplainsWhyNothingWasRead() {
        val text = """
            Enpara’daki tüm hesaplarınızın 27/09/2025 saat 05:00 itibarıyla özeti aşağıda bulunmaktadır.
            Hesap adı/tipi Vade ve faiz oranı* Vade sonu Bakiye
            Vadesiz TL 1.960,00 TL
            Kredi kartı Toplam limit** Toplam borç
            Enpara Kredi Kartı 10.000,00 TL 9.361,62 TL
            Enpara Bank A.Ş.
        """.trimIndent()
        val f = assertIs<Outcome.Failed>(DocumentReader.fromPdfTexts(listOf(text), today))
        assertTrue("işlem listesi yok" in f.message || "no transaction list" in f.message, f.message)
    }

    @Test fun unknownBankPdfFallsBackToRowsAndPreview() {
        val text = """
            ÖRNEK BANK KREDİ KARTI EKSTRESİ
            Hesap Kesim Tarihi: 05.12.2026
            İşlem Tarihi Açıklama Tutar
            03.11.2026 MIGROS ANKARA 1.234,56 TL
            04.11.2026 SPOTIFY P1234 STOCKHOLM
            SE 59,99 TL
            05.11.2026 ÖDEME - TEŞEKKÜRLER -2.000,00 TL
            Toplam 1.294,55 TL
        """.trimIndent()
        val t = assertIs<Outcome.Table>(DocumentReader.fromPdfTexts(listOf(text), today))
        val p = CsvImport.preview(t.csv, "Örnek", "")
        assertEquals(3, p.statement.transactions.size)
        assertEquals("SPOTIFY P1234 STOCKHOLM SE", p.statement.transactions[1].description)
        assertEquals(Money.parseTr("59,99"), p.statement.transactions[1].amount)
        assertTrue(p.statement.transactions[2].amount.isNegative)
    }

    @Test fun genericRowsReadSignSuffixAndBalanceColumn() {
        val rows = GenericRows.extract("""
            01/11/2026 14:22 KIRA ODEMESI 12.000,00- 3.000,00
            2026-11-02 MAAS 25,000.00 28,000.00
        """.trimIndent())
        assertEquals(listOf("12.000,00-", "25,000.00"), rows.map { it.amount })
        assertEquals(listOf("KIRA ODEMESI", "MAAS"), rows.map { it.description })
    }

    @Test fun htmlTableDisguisedAsXlsInCp1254() {
        val html = "<html><body><table><tr><td colspan=3>Hesap Dökümü</td></tr>" +
            "<tr><th>Tarih</th><th>Açıklama</th><th>Tutar</th></tr>" +
            "<tr><td>01.11.2026</td><td>ŞOK &amp; MARKET</td><td>-1.234,56</td></tr></table></body></html>"
        val bytes = html.map { c -> when (c) { 'Ş' -> 0xDE; 'ö' -> 0xF6; 'ü' -> 0xFC; 'ç' -> 0xE7; 'ı' -> 0xFD; else -> c.code }.toByte() }.toByteArray()
        assertEquals(DocumentReader.Kind.SPREADSHEET, DocumentReader.kindOf("dokum.xls", bytes.copyOf(16)))
        val t = assertIs<Outcome.Table>(DocumentReader.fromSpreadsheet(bytes))
        val p = CsvImport.preview(t.csv, "X", "")
        assertEquals("ŞOK & MARKET", p.statement.transactions.single().description)
        assertEquals(Money.parseTr("1.234,56"), p.statement.transactions.single().amount)
    }

    @Test fun spreadsheetMlDatesAndSkippedCells() {
        val xml = """<?xml version="1.0"?><Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet" xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet"><Worksheet><Table>
            <Row><Cell><Data ss:Type="String">Tarih</Data></Cell><Cell><Data ss:Type="String">Açıklama</Data></Cell><Cell><Data ss:Type="String">Tutar</Data></Cell></Row>
            <Row><Cell><Data ss:Type="DateTime">2026-11-17T00:00:00.000</Data></Cell><Cell ss:Index="3"><Data ss:Type="Number">-12.5</Data></Cell></Row>
            </Table></Worksheet></Workbook>"""
        val rows = Spreadsheet.read(xml.encodeToByteArray())!!
        assertEquals(listOf("17.11.2026", "", "-12.5"), rows[1])
    }

    @Test fun csvWithPreambleStartsAtHeader() {
        val t = assertIs<Outcome.Table>(DocumentReader.fromTextFile("Hesap No;123\n\nTarih;Açıklama;Tutar\n01/11/2026;MIGROS;-20,00\n02/11/2026;A101;-5,00\n"))
        assertEquals(2, CsvImport.preview(t.csv, "X", "").statement.transactions.size)
    }

    @Test fun textDecodeFallsBackToWindows1254() {
        val b = byteArrayOf(0xDE.toByte(), 0xF0.toByte(), 0xFD.toByte(), 0xDD.toByte())
        assertEquals("Şğıİ", TextDecode.decode(b))
        assertEquals("ÖDEME", TextDecode.decode("ÖDEME".encodeToByteArray()))
    }

    @Test fun fileKindComesFromContentNotExtension() {
        assertEquals(DocumentReader.Kind.PDF, DocumentReader.kindOf("ekstre.xls", "%PDF-1.7".encodeToByteArray()))
        assertEquals(DocumentReader.Kind.IMAGE, DocumentReader.kindOf("a.bin", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals(DocumentReader.Kind.BACKUP, DocumentReader.kindOf("x.erpyedek", ByteArray(4)))
    }
}
