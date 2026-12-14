package erp.core

import erp.core.pdf.PdfTextExtractor
import java.io.File
import kotlin.test.Test

/** Geliştirme aracı: -Ddump.in ve -Ddump.out verilirse PDF metnini dosyaya döker. */
class DumpPdfText {
    @Test
    fun dump() {
        val input = System.getProperty("dump.in") ?: return
        val out = File(System.getProperty("dump.out"))
        out.mkdirs()
        File(input).listFiles { f -> f.extension.equals("pdf", true) }?.forEach { pdf ->
            File(out, pdf.nameWithoutExtension + ".txt").writeText(PdfTextExtractor.extract(pdf))
        }
    }
}
