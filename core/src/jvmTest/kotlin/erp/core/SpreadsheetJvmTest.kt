package erp.core

import erp.core.io.Inflate
import erp.core.io.Spreadsheet
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Ortak koddaki DEFLATE çözücü ve .xlsx okuyucu, Java'nın kendi sıkıştırıcısıyla üretilen verilerle denenir. */
class SpreadsheetJvmTest {
    private fun deflateRaw(data: ByteArray, level: Int): ByteArray {
        val d = Deflater(level, true)
        d.setInput(data); d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        return out.toByteArray()
    }

    @Test fun inflateMatchesJavaDeflater() {
        val rnd = Random(7)
        val samples = listOf(
            ByteArray(0),
            "merhaba dünya ".repeat(5000).encodeToByteArray(),
            ByteArray(200_000) { rnd.nextInt(256).toByte() },
            ByteArray(300_000) { (it % 17 + rnd.nextInt(3)).toByte() },
        )
        for (s in samples) for (level in listOf(0, 1, 6, 9)) {
            assertContentEquals(s, Inflate.inflate(deflateRaw(s, level)), "seviye $level, ${s.size} bayt")
        }
    }

    @Test fun xlsxWithSharedStringsDatesAndInlineStrings() {
        val files = mapOf(
            "[Content_Types].xml" to "<Types/>",
            "xl/workbook.xml" to "<workbook><sheets><sheet name=\"S\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/sharedStrings.xml" to """<sst><si><t>İşlem Tarihi</t></si><si><t>Açıklama</t></si><si><t>Tutar</t></si><si><r><t>ŞOK </t></r><r><t>MARKET &amp; CO</t></r><rPh><t>x</t></rPh></si></sst>""",
            "xl/styles.xml" to """<styleSheet><numFmts count="1"><numFmt numFmtId="164" formatCode="dd\.mm\.yyyy"/></numFmts><cellXfs count="3"><xf numFmtId="0"/><xf numFmtId="164"/><xf numFmtId="4"/></cellXfs></styleSheet>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData>
                <row r="1"><c r="A1"><is><t>Ünvan</t></is></c></row>
                <row r="3"><c r="A3" t="s"><v>0</v></c><c r="B3" t="s"><v>1</v></c><c r="C3" t="s"><v>2</v></c></row>
                <row r="4"><c r="A4" s="1"><v>46343</v></c><c r="B4" t="s"><v>3</v></c><c r="C4" s="2"><v>-1234.5</v></c></row>
                <row r="5"><c r="A5" s="1"><v>46344</v></c><c r="C5" s="2"><v>-12</v></c><c r="B5" t="inlineStr"><is><t>A101</t></is></c></row>
                </sheetData></worksheet>""",
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        val rows = Spreadsheet.read(out.toByteArray())!!
        assertEquals(listOf("Ünvan", "", ""), rows[0])
        assertEquals(listOf("İşlem Tarihi", "Açıklama", "Tutar"), rows[1])
        assertEquals(listOf("17.11.2026", "ŞOK MARKET & CO", "-1234.50"), rows[2])
        assertEquals(listOf("18.11.2026", "A101", "-12"), rows[3])
    }
}
