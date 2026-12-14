package erp.core

import erp.core.parse.DocumentReader
import erp.core.pdf.PdfTextExtractor
import java.io.File
import kotlin.test.Test

/**
 * Gerçek belgelerle genel okuyucunun uçtan uca denemesi (PDF, Excel, CSV). Kişisel veri içerdiği için dosyalar
 * repoda tutulmaz: ./gradlew :core:jvmTest --tests erp.core.RealDocumentsTest -Dstatements.dir=/klasor
 */
class RealDocumentsTest {
    @Test
    fun readAll() {
        val dir = System.getProperty("statements.dir") ?: return
        val today = kotlinx.datetime.LocalDate(2026, 12, 13)
        File(dir).listFiles().orEmpty().sortedBy { it.name }.forEach { f ->
            val bytes = f.readBytes()
            val out = when (DocumentReader.kindOf(f.name, bytes.copyOf(minOf(16, bytes.size)))) {
                DocumentReader.Kind.PDF -> DocumentReader.fromPdfTexts(listOf(PdfTextExtractor.extract(bytes)), today)
                DocumentReader.Kind.SPREADSHEET -> DocumentReader.fromSpreadsheet(bytes)
                DocumentReader.Kind.TEXT -> DocumentReader.fromTextFile(erp.core.io.TextDecode.decode(bytes))
                else -> null
            }
            println("== ${f.name}")
            when (out) {
                is DocumentReader.Outcome.Statement -> erp.core.parse.StatementParsers.parse(out.raw).let { st ->
                    println("   EKSTRE ${st.bank} *${st.cardLast4} ${st.statementDate} borç ${st.totalDebt} hesaplanan ${st.computedDebt} tutuyor=${st.reconciles} işlem ${st.transactions.size}")
                    st.transactions.forEach { println("   · $it") }
                }
                is DocumentReader.Outcome.Recent -> out.results.forEach { r -> println("   GÜNCEL ${r.bank} *${r.cardLast4}"); r.transactions.forEach { println("   · $it") } }
                is DocumentReader.Outcome.Table -> {
                    println("   TABLO ${out.note}")
                    println(out.csv.lines().take(6).joinToString("\n").prependIndent("   | "))
                    val p = erp.core.io.CsvImport.preview(out.csv, "Test", "")
                    println("   ÖNİZLEME ${p.statement.transactions.size} işlem, ${p.skipped} atlandı, çevrildi=${p.flipped}, toplam ${p.statement.totalDebt}")
                    p.statement.transactions.take(3).forEach { println("   · $it") }
                }
                is DocumentReader.Outcome.Failed -> println("   HATA ${out.message}")
                null -> println("   (atlandı)")
            }
        }
    }
}
