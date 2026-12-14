package erp.android

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/**
 * PDF ekstreden düz metin (masaüstüyle aynı PDFBox, Android uyarlaması). Tamamen cihazda çalışır.
 * Konuma göre sıralı ve PDF'teki sırayla iki aday döner; okuyucu tutarları ekstre borcuyla tutanı seçer (iOS'taki gibi).
 */
class AndroidPdf(context: Context) {
    init { PDFBoxResourceLoader.init(context.applicationContext) }

    fun texts(path: String): List<String> = PDDocument.load(File(path)).use { doc ->
        listOf(true, false).map { sorted -> PDFTextStripper().apply { sortByPosition = sorted }.getText(doc) }.distinct()
    }
}
