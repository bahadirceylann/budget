package erp.core.pdf

import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File

/** PDF'ten konum sıralı düz metin çıkarır. */
object PdfTextExtractor {
    init {
        // Bazı banka PDF'lerindeki eksik font eşlemeleri için çıkan uyarıları sustur
        java.util.logging.Logger.getLogger("org.apache.pdfbox").level = java.util.logging.Level.SEVERE
    }

    fun extract(file: File): String = Loader.loadPDF(file).use { doc ->
        PDFTextStripper().apply { sortByPosition = true }.getText(doc)
    }

    fun extract(bytes: ByteArray): String = Loader.loadPDF(bytes).use { doc ->
        PDFTextStripper().apply { sortByPosition = true }.getText(doc)
    }
}
