package erp.core.parse

import erp.core.io.Csv
import erp.core.io.Spreadsheet
import erp.core.io.TextDecode
import erp.core.model.*
import erp.core.text.TrText
import erp.core.text.tr
import kotlinx.datetime.LocalDate

/**
 * İçe alınan her dosyanın (PDF, Excel, CSV, fotoğraf) ortak okuyucusu. Dosyanın ne olduğu uzantıdan değil
 * içerikten anlaşılır ve sonuç dört yoldan birine gider:
 *  - [Outcome.Statement]: tanınan bankanın ekstresi, doğrudan kaydedilir;
 *  - [Outcome.Recent]: kartın henüz ekstreye girmemiş hareketleri (Garanti "Dönemiçi İşlemler", ekran görüntüsü);
 *    ekran görüntüsü önizlemesinden karta eklenir;
 *  - [Outcome.Table]: tarih + açıklama + tutar satırları bulunan her şey (tanınmayan bankanın PDF'i, Excel, CSV);
 *    CSV içe aktarma önizlemesinden geçer, kullanıcı sütunları ve kartı görür;
 *  - [Outcome.Failed]: okunacak işlem yok; neden ve ne yapılabileceği söylenir.
 * Hiçbir yol dosyayı cihaz dışına göndermez.
 */
object DocumentReader {
    sealed interface Outcome {
        /** [raw]: saklanacak ham metin (yeniden okuma ve yedek için). */
        data class Statement(val raw: String) : Outcome
        data class Recent(val results: List<ScreenshotResult>) : Outcome
        /** [csv]: CSV içe aktarma önizlemesinin okuyacağı tablo; [note]: önizlemede gösterilecek açıklama. */
        data class Table(val csv: String, val note: String? = null) : Outcome
        data class Failed(val message: String) : Outcome
    }

    enum class Kind { PDF, SPREADSHEET, TEXT, IMAGE, BACKUP, UNKNOWN }

    /** Dosya türü: önce içerik (sihirli baytlar), sonra uzantı. */
    fun kindOf(name: String, head: ByteArray): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        fun starts(vararg b: Int) = head.size >= b.size && b.indices.all { head[it] == b[it].toByte() }
        return when {
            ext == "erpyedek" -> Kind.BACKUP
            starts(0x25, 0x50, 0x44, 0x46) -> Kind.PDF // %PDF
            Spreadsheet.isXlsx(head) && ext !in setOf("zip") -> Kind.SPREADSHEET
            Spreadsheet.isOle(head) -> Kind.SPREADSHEET
            starts(0xFF, 0xD8, 0xFF) || starts(0x89, 0x50, 0x4E, 0x47) || starts(0x47, 0x49, 0x46) -> Kind.IMAGE
            head.size > 12 && head.copyOfRange(4, 8).decodeToString() == "ftyp" -> Kind.IMAGE // HEIC / HEIF
            ext == "pdf" -> Kind.PDF
            ext in setOf("xlsx", "xls", "xlsm", "ods") -> Kind.SPREADSHEET
            ext in setOf("jpg", "jpeg", "png", "heic", "heif", "gif", "webp", "tif", "tiff", "bmp") -> Kind.IMAGE
            ext in setOf("csv", "tsv", "txt", "html", "htm", "xml", "") -> Kind.TEXT
            else -> Kind.UNKNOWN
        }
    }

    // ── PDF ──

    /**
     * PDF'ten çıkarılmış metin adaylarından (farklı sıralamalar ya da OCR) sonuç. Önce bilinen ekstre okuyucuları,
     * sonra bilinen ara dökümler, en son genel satır okuyucu denenir; bilinen bir bankanın okuyucusu tökezlese
     * bile işlemler önizlemeyle kurtarılır.
     */
    fun fromPdfTexts(candidates: List<String>, today: LocalDate): Outcome {
        val texts = candidates.filter { it.isNotBlank() }
        if (texts.isEmpty()) return Outcome.Failed(tr(
            "PDF'te okunabilir metin yok (taranmış belge olabilir).",
            "The PDF has no readable text (it may be a scanned document).",
        ))
        val statementError = runCatching { return Outcome.Statement(StatementParsers.parseBest(texts).second) }.exceptionOrNull()
        texts.firstNotNullOfOrNull { GarantiInterimParser.parse(it) }?.let { return Outcome.Recent(listOf(it)) }
        return fromText(texts, statementError)
    }

    /** Düz metinden (PDF ya da OCR satırları) genel işlem tablosu. */
    private fun fromText(texts: List<String>, statementError: Throwable?): Outcome {
        val rows = texts.map { GenericRows.extract(it) }.maxBy { it.size }
        val known = texts.firstNotNullOfOrNull { t -> StatementParsers.detect(t) }
        if (rows.isNotEmpty()) {
            val note = if (known != null && known.bank != Bank.OTHER) tr(
                "${known.bank.displayName} ekstresinin bu düzeni tam okunamadı (${statementError?.message}). İşlemler satır satır bulundu; kontrol edip ekleyin.",
                "This ${known.bank.displayName} statement layout couldn't be fully read (${statementError?.message}). Transactions were found line by line; check them before adding.",
            ) else tr(
                "Bu belgenin bankası tanınmadı; tarih ve tutar içeren satırlar bulundu. Kontrol edip ekleyin.",
                "This document's bank wasn't recognised; rows with a date and amount were found. Check them before adding.",
            )
            return Outcome.Table(GenericRows.toCsv(rows), note)
        }
        val all = texts.joinToString("\n")
        val folded = TrText.fold(all)
        return Outcome.Failed(when {
            known != null && known.bank != Bank.OTHER && statementError != null ->
                tr("${known.bank.displayName} ekstresi okunamadı: ${statementError.message}", "Could not read the ${known.bank.displayName} statement: ${statementError.message}")
            "VARLIK VE BORC" in folded || ("BAKIYE" in folded && "TOPLAM BORC" in folded) -> tr(
                "Bu belge bir bakiye / varlık özeti; içinde işlem listesi yok. Kart ekstresini ya da hesap hareketleri dökümünü yükleyin.",
                "This document is a balance summary with no transaction list. Import the card statement or the account transaction export instead.",
            )
            else -> tr(
                "Bu belgede tarih ve tutar içeren işlem satırı bulunamadı. Bankanızın internet şubesinden işlemleri PDF ekstre, Excel ya da CSV olarak indirip yeniden deneyin.",
                "No transaction rows with a date and amount were found. Download the transactions from your online banking as a PDF statement, Excel or CSV and try again.",
            )
        })
    }

    // ── Tablolar ──

    /** Excel / CSV / HTML: tabloya çevrilip önizlemeye gider. Bu uygulamanın kendi biçimleri de buradan geçer. */
    fun fromSpreadsheet(bytes: ByteArray): Outcome {
        val rows = runCatching { Spreadsheet.read(bytes) }.getOrElse { e ->
            return Outcome.Failed(tr("Excel dosyası okunamadı: ${e.message}", "Could not read the Excel file: ${e.message}"))
        }
        if (rows == null) return fromTextFile(TextDecode.decode(bytes))
        if (rows.size < 2) return Outcome.Failed(tr("Excel dosyasında okunacak satır yok.", "The Excel file has no rows to read."))
        return Outcome.Table(Spreadsheet.toCsv(headerFirst(rows)))
    }

    /** Metin dosyası: CSV/TSV ise olduğu gibi, HTML tablosuysa tabloya çevrilip, düz metinse satır satır. */
    fun fromTextFile(text: String): Outcome {
        if (text.isBlank()) return Outcome.Failed(tr("Dosya boş.", "The file is empty."))
        if (Spreadsheet.isMarkupTable(text)) {
            val rows = Spreadsheet.readMarkup(text)
            if (rows.size >= 2) return Outcome.Table(Spreadsheet.toCsv(headerFirst(rows)))
        }
        val rows = Csv.parse(text)
        val tabular = rows.count { it.size >= 2 } >= rows.size / 2 && rows.size >= 2
        if (tabular) {
            // Üstteki bilgi satırları (hesap no, ad) atılınca dosya yeniden yazılır; başlık zaten ilk satırsa olduğu gibi kalır
            val body = headerFirst(rows)
            return Outcome.Table(if (body.size == rows.size) text else Csv.write(body.first(), body.drop(1)))
        }
        return fromText(listOf(text), null)
    }

    /**
     * Banka dökümlerinin üstünde ad, hesap no, tarih aralığı gibi bilgi satırları olur; tablo başlığı
     * ("Tarih ... Tutar") ondan sonradır. Başlık bulunursa üstündeki satırlar atılır, altındaki toplam satırları da.
     */
    internal fun headerFirst(rows: List<List<String>>): List<List<String>> {
        val words = listOf("TARIH", "DATE", "ACIKLAMA", "ISLEM", "TUTAR", "AMOUNT", "BORC", "ALACAK", "DESCRIPTION", "BAKIYE")
        val h = rows.take(60).indexOfFirst { r -> r.count { c -> val f = TrText.fold(c); words.any { it in f } && c.length < 40 } >= 2 }
        // Alt bilgi ve toplam satırları atılmaz: tarihi ya da tutarı okunamayan satırları önizleme kendisi atlar
        return if (h > 0) rows.drop(h) else rows
    }

    // ── Görüntüler ──

    /**
     * Fotoğraflardan (cihazda OCR) okunan dökümler. Banka uygulamasının hareket ekranıysa ekran görüntüsü
     * önizlemesine; değilse (kâğıt ekstrenin fotoğrafı, taranmış PDF) satırlara çevrilip PDF gibi okunur.
     */
    fun fromImageDumps(dumps: List<String>, today: LocalDate): Outcome {
        if (dumps.isEmpty()) return Outcome.Failed(tr("Görüntüde metin bulunamadı.", "No text was found in the image."))
        val items = dumps.map { OcrText.parseDump(it) }
        val results = items.map { ScreenshotParser.parse(it, today) }
        val texts = items.map { OcrLines.toText(it) }
        val statement = runCatching { StatementParsers.parseBest(listOf(texts.joinToString("\n"))) }.getOrNull()
        if (statement != null && statement.first.reconciles) return Outcome.Statement(statement.second)
        if (results.any { it.transactions.isNotEmpty() }) return Outcome.Recent(results)
        return fromPdfTexts(listOf(texts.joinToString("\n")), today).let {
            if (it is Outcome.Failed) Outcome.Failed(tr(
                "Görüntüde tarih ve tutar içeren hareket bulunamadı. Banka uygulamasındaki hareket listesinin ya da ekstrenin net bir görüntüsünü seçin.",
                "No transactions with a date and amount were found in the image. Choose a clear picture of the transaction list or the statement.",
            )) else it
        }
    }
}

/** OCR kutularını (0–1 koordinatlı) satırlara dizer: aynı yükseklikteki kutular soldan sağa birleşir. */
object OcrLines {
    fun toText(items: List<OcrText>): String {
        val rows = mutableListOf<MutableList<OcrText>>()
        for (o in items.sortedBy { it.y + it.h / 2 }) {
            val mid = o.y + o.h / 2
            val row = rows.lastOrNull()?.takeIf { r -> r.any { kotlin.math.abs((it.y + it.h / 2) - mid) < minOf(it.h, o.h) * 0.6 } }
            if (row != null) row += o else rows += mutableListOf(o)
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.x }.joinToString(" ") { it.text } }
    }
}

/**
 * Bankası tanınmayan metinde işlem satırlarını bulur: satır tarihle başlar, tutarla biter. Tutarı ayrı satıra
 * taşmış işlemler (iki-üç satıra bölünen açıklama) birleştirilir. Satırın sonunda iki tutar varsa (hesap
 * dökümlerinde "tutar bakiye") ilki işlem tutarıdır.
 */
object GenericRows {
    data class Row(val date: LocalDate, val description: String, val amount: String)

    private const val NUM_DATE = """\d{1,2}[./-]\d{1,2}[./-](?:\d{4}|\d{2})"""
    private val START = Regex("""^($NUM_DATE|\d{4}-\d{2}-\d{2}|\d{1,2} (?:${TrText.MONTH_NAMES}) \d{4})(?:\s+\d{1,2}:\d{2}(?::\d{2})?)?\s+(.*)$""", RegexOption.IGNORE_CASE)
    /** Sonda tutar: işaret önde ya da sonda, ardından isteğe bağlı para birimi. */
    private const val MONEY = """[-+]?\s?(?:\d{1,3}(?:[.,]\d{3})+|\d+)[.,]\d{2}\s?[-+]?"""
    private val END = Regex("""^(.*?)\s*($MONEY)(?:\s*(?:TL|TRY|₺))?(?:\s+($MONEY)(?:\s*(?:TL|TRY|₺))?)?$""", RegexOption.IGNORE_CASE)
    private val SKIP = listOf("TOPLAM", "SON ODEME", "HESAP KESIM", "DEVIR", "ONCEKI DONEM", "ASGARI", "BAKIYE")

    fun extract(text: String): List<Row> {
        val lines = text.lines().map { TrText.squash(it) }.filter { it.isNotEmpty() }
        val out = mutableListOf<Row>()
        var i = 0
        while (i < lines.size) {
            val start = START.find(lines[i])
            if (start == null) { i++; continue }
            var body = start.groupValues[2]
            var end = END.find(body)
            var k = 0
            while ((end == null || !hasLetters(end.groupValues[1])) && k < 2) {
                val next = lines.getOrNull(i + k + 1) ?: break
                if (START.containsMatchIn(next)) break
                k++
                body = "$body $next"
                end = END.find(body)
            }
            i += k + 1
            val m = end ?: continue
            val desc = m.groupValues[1].trim().trimEnd('-', '/', ':').trim()
            if (!hasLetters(desc) || SKIP.any { it in TrText.fold(desc) && desc.length < 30 }) continue
            val date = parseDate(start.groupValues[1]) ?: continue
            out += Row(date, desc, m.groupValues[2].replace(" ", ""))
        }
        return out
    }

    private fun hasLetters(s: String) = s.count { it.isLetter() } >= 2

    private fun parseDate(s: String): LocalDate? = runCatching {
        Regex("""^(\d{1,2}) (\p{L}+) (\d{4})$""").find(s)?.let { return@runCatching TrText.parseTextDate(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        erp.core.io.CsvImport.parseDate(s)
    }.getOrNull()

    fun toCsv(rows: List<Row>): String = Csv.write(
        listOf(tr("Tarih", "Date"), tr("Açıklama", "Description"), tr("Tutar", "Amount")),
        rows.map { r ->
            listOf("${r.date.day.toString().padStart(2, '0')}.${(r.date.month.ordinal + 1).toString().padStart(2, '0')}.${r.date.year}", r.description, r.amount)
        },
    )
}

/**
 * Garanti BBVA "Dönemiçi İşlemler" dökümü: kartın son ekstreden bu yana yaptığı ve bekleyen (açık provizyon)
 * harcamaları. Ekstre değildir, borç bilgisi yoktur; hareketler ekran görüntüsünden eklenenler gibi karta eklenir.
 */
object GarantiInterimParser {
    private val TX = Regex("""^(\d{2}/\d{2}/\d{4}) (.+?) (-?\d{1,3}(?:\.\d{3})*,\d{2})$""")
    private val DATED = Regex("""^\d{2}/\d{2}/\d{4} """)
    private val INSTALLMENT = Regex("""\s*\((\d+)/(\d+)\)""")
    /** Sonda Garanti'nin etiketi: "Giyim / Aksesuar", "Market / Gıda" */
    private val LABEL = Regex("""\s+(\p{Lu}\p{Ll}+(?: \p{Ll}+)* / \p{Lu}[\p{L} ]*)$""")

    fun canParse(text: String): Boolean {
        val f = TrText.fold(text)
        return "GARANTI" in f && ("DONEMICI ISLEMLER" in f || "DONEM ICI ISLEMLER" in f)
    }

    fun parse(text: String): ScreenshotResult? {
        if (!canParse(text)) return null
        val last4 = Regex("""\d{4} \*{4} \*{4} (\d{4})""").find(text)?.groupValues?.get(1)
        val lines = text.lines().map { TrText.squash(it) }.filter { it.isNotEmpty() }
        val txs = mutableListOf<StatementTransaction>()
        var provision = false
        var i = 0
        while (i < lines.size) {
            var line = lines[i]
            val f = TrText.fold(line)
            if (f.startsWith("ACIK PROVIZYON")) provision = true
            if (f.startsWith("DONEMICI ISLEMLER") || f.startsWith("DONEM ICI ISLEMLER")) provision = false
            if (DATED.containsMatchIn(line) && !TX.matches(line)) {
                // Etiket ya da açıklama alt satıra taşmış: "… Giyim /" + "Aksesuar 624,85"
                for (k in 1..2) {
                    val next = lines.getOrNull(i + k) ?: break
                    if (DATED.containsMatchIn(next) || TrText.fold(next).startsWith("TOPLAM")) break
                    if (TX.matches("$line $next")) { line = "$line $next"; i += k; break }
                    line = "$line $next"
                }
            }
            i++
            val m = TX.find(line) ?: continue
            val date = runCatching { TrText.parseNumericDate(m.groupValues[1]) }.getOrNull() ?: continue
            var desc = m.groupValues[2]
            val raw = Money.parseTr(m.groupValues[3])
            // Açık provizyonlar dökümde eksi yazılır ama bekleyen harcamadır
            val amount = if (provision) raw.abs() else raw
            val category = LABEL.find(desc)?.groupValues?.get(1)
            if (category != null) desc = desc.replace(LABEL, "")
            val inst = INSTALLMENT.find(desc)?.let { Installment(it.groupValues[1].toInt(), it.groupValues[2].toInt(), amount.abs() * it.groupValues[2].toInt()) }
            if (inst != null) desc = desc.replace(INSTALLMENT, "")
            desc = TrText.squash(desc)
            txs += StatementTransaction(date, desc, amount, Classifier.classify(desc, amount), inst, bankCategory = category)
        }
        return ScreenshotResult(Bank.GARANTI, last4, txs)
    }
}
