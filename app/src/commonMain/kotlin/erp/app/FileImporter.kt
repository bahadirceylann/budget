package erp.app

import erp.app.ui.monthLabel
import erp.core.ai.AiException
import erp.core.ai.DocumentAi
import erp.core.ai.OpenRouter
import erp.core.io.TextDecode
import erp.core.model.CardStatement
import erp.core.parse.DocumentReader
import erp.core.parse.DocumentReader.Kind
import erp.core.parse.DocumentReader.Outcome
import erp.core.parse.ScreenshotResult
import erp.core.parse.StoredStatementParser
import erp.core.text.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * Seçilen, sürüklenen ya da başka uygulamadan gelen dosyaların tek giriş kapısı (iOS, Android, masaüstü).
 *
 * Yapay zekâ anahtarı girilmişse ekstre PDF'leri ve ekran görüntüleri doğrudan modele gönderilir (her bankayı
 * okur, işyeri adını sadeleştirir, kategoriyi seçer); Excel / CSV önce cihazda okunur, tanınmazsa metin olarak
 * modele gider. Anahtar yoksa, bağlantı yoksa ya da model okuyamazsa cihazdaki okuyuculara ([DocumentReader])
 * dönülür ve bu bir notla söylenir.
 *
 * [pdfTexts]: PDF'ten düz metin adayları (iOS'ta PDFKit, Android ve masaüstünde PDFBox); null ise PDF okunamaz.
 * [ocrPdf]: metni olmayan (taranmış) PDF'in sayfalarının OCR dökümleri. [ocrImage]: görüntü dosyasının OCR dökümü.
 * [aiImage]: görüntüyü modele gidecek boyuta getirir (uzun kenar ≤ 2000 px, JPEG); null dönerse ham bayt denenir.
 * [readBytes]: dosyanın içeriği (yoksa null). [discard]: uygulamanın aldığı geçici kopyayı siler.
 */
class FileImporter(
    private val pdfTexts: (() -> ((String) -> List<String>)?),
    private val readBytes: (String) -> ByteArray?,
    private val discard: (String) -> Unit,
    private val ocrPdf: ((String) -> List<String>)? = null,
    private val ocrImage: ((String) -> String?)? = null,
    private val aiImage: ((ByteArray) -> OpenRouter.Part.Image?)? = null,
) {
    private val scope = MainScope()

    /** Okuma sonucu: cihazdaki okuyucudan ya da yapay zekâdan. */
    private class Results {
        val local = mutableListOf<Pair<String, Outcome>>()
        val ai = mutableListOf<Pair<String, DocumentAi.Reading>>()
        val notes = mutableListOf<String>()
    }

    fun open(state: AppState, paths: List<String>) {
        if (paths.isEmpty()) return
        // Yedek dosyası parola girilene kadar gerekir; geri yüklemeden sonra silinir
        paths.firstOrNull { it.substringAfterLast('.', "").equals("erpyedek", ignoreCase = true) }?.let { backup ->
            paths.filter { it != backup }.forEach(discard)
            state.dialog = Dialog.Backup(backup)
            return
        }
        val ai = state.ai?.takeIf { it.hasKey }
        if (ai != null) state.notify(tr("Yapay zekâyla okunuyor…", "Reading with AI…"))
        else if (paths.size > 1) state.notify(tr("${paths.size} dosya okunuyor…", "Reading ${paths.size} files…"))
        scope.launch {
            val today = state.today
            val results = withContext(BlockingDispatcher) { read(paths, today, ai) }
            present(state, results)
        }
    }

    /**
     * Fotoğraflar'dan seçilen görüntüler (iOS): [images] modele gidecek JPEG'ler, [dumps] aynı görüntülerin cihazdaki
     * OCR dökümleri (anahtar yoksa ya da model okuyamazsa kullanılır).
     */
    fun openImages(state: AppState, images: List<ByteArray>, dumps: List<String>) {
        if (images.isEmpty() && dumps.isEmpty()) return
        val ai = state.ai?.takeIf { it.hasKey && images.isNotEmpty() }
        if (ai != null) state.notify(tr("Görüntü yapay zekâyla okunuyor…", "Reading the image with AI…"))
        scope.launch {
            val today = state.today
            val r = Results()
            withContext(BlockingDispatcher) {
                val parts = images.map { OpenRouter.Part.Image(it, "image/jpeg") }
                val read = ai?.let { readImagesWithAi(it, tr("Görüntü", "Image"), parts, today, r) } ?: false
                if (!read && dumps.isNotEmpty()) r.local += tr("Görüntü", "Image") to DocumentReader.fromImageDumps(dumps, today)
            }
            present(state, r)
        }
    }

    /** Eski giriş (yalnızca OCR dökümleri). */
    fun openImageDumps(state: AppState, dumps: List<String>) = openImages(state, emptyList(), dumps)

    private suspend fun read(paths: List<String>, today: LocalDate, ai: AiService?): Results {
        val r = Results()
        val imagePaths = mutableListOf<String>()
        try {
            for (path in paths) {
                val name = path.substringAfterLast('/')
                runCatching { readOne(path, name, today, ai, r, imagePaths) }
                    .onFailure { e -> if (e is CancellationException) throw e; r.local += name to Outcome.Failed(tr("Dosya okunamadı: ${e.message ?: e}", "Could not read file: ${e.message ?: e}")) }
            }
            if (imagePaths.isNotEmpty()) readImages(imagePaths, today, ai, r)
        } finally {
            paths.forEach(discard)
        }
        return r
    }

    private suspend fun readOne(path: String, name: String, today: LocalDate, ai: AiService?, r: Results, imagePaths: MutableList<String>) {
        val bytes = readBytes(path) ?: return run { r.local += name to Outcome.Failed(tr("Dosya bulunamadı.", "File not found.")) }
        if (bytes.size > MAX_BYTES) return run { r.local += name to Outcome.Failed(tr("Dosya çok büyük (en fazla 32 MB).", "File is too large (max 32 MB).")) }
        when (DocumentReader.kindOf(name, bytes.copyOf(minOf(16, bytes.size)))) {
            Kind.PDF -> {
                if (ai != null && bytes.size <= MAX_AI_PDF && tryAi(ai, name, DocumentAi.Input.Pdf(bytes), today, r)) return
                r.local += name to readPdfLocally(path, today)
            }
            Kind.SPREADSHEET, Kind.TEXT -> {
                val isText = DocumentReader.kindOf(name, bytes.copyOf(minOf(16, bytes.size))) == Kind.TEXT
                val local = if (isText) DocumentReader.fromTextFile(TextDecode.decode(bytes)) else DocumentReader.fromSpreadsheet(bytes)
                // Cihazdaki okuyucu tanıdıysa (bilinen biçim) o kullanılır; tanımadığı tablo modele metin olarak gider
                val text = when {
                    local is Outcome.Table -> local.csv
                    local is Outcome.Failed && isText -> TextDecode.decode(bytes)
                    else -> null
                }
                if (ai != null && text != null && tryAi(ai, name, DocumentAi.Input.Table(text, name), today, r)) return
                r.local += name to local
            }
            Kind.IMAGE -> imagePaths += path
            Kind.BACKUP -> Unit
            Kind.UNKNOWN -> r.local += name to Outcome.Failed(tr(
                "Bu dosya türü okunamıyor. PDF ekstre, Excel (.xlsx / .xls), CSV, fotoğraf ya da .erpyedek yedek seçin.",
                "This file type can't be read. Choose a PDF statement, Excel (.xlsx / .xls), CSV, a photo or an .erpyedek backup.",
            ))
        }
    }

    private fun readPdfLocally(path: String, today: LocalDate): Outcome {
        val reader = pdfTexts() ?: return Outcome.Failed(tr("PDF okuyucu hazır değil.", "PDF reader is not ready."))
        val texts = reader(path)
        val ocr = ocrPdf
        return if (texts.all { it.isBlank() } && ocr != null) DocumentReader.fromImageDumps(ocr(path), today)
        else DocumentReader.fromPdfTexts(texts, today)
    }

    /** Görüntüler birlikte okunur: aynı listenin üst üste binen ekran görüntüleri tek sonuçta birleşsin. */
    private suspend fun readImages(paths: List<String>, today: LocalDate, ai: AiService?, r: Results) {
        val names = paths.joinToString(", ") { it.substringAfterLast('/') }
        if (ai != null) {
            val parts = paths.map { p -> readBytes(p)?.let { b -> aiImage?.invoke(b) ?: rawImage(b) } }
            if (parts.all { it != null } && readImagesWithAi(ai, names, parts.filterNotNull(), today, r)) return
            if (parts.any { it == null }) r.notes += tr("Görüntü modele gönderilemeyecek kadar büyük; cihazda okundu.", "The image is too large to send; it was read on the device.")
        }
        val ocr = ocrImage ?: return run {
            r.local += names to Outcome.Failed(tr(
                "Bu cihazda fotoğraftan okuma için yapay zekâ anahtarı gerekir (Ayarlar › Yapay zekâ). İşlemleri PDF ekstre, Excel ya da CSV olarak da yükleyebilirsiniz.",
                "Reading photos on this device needs an AI key (Settings › AI). You can also import the transactions as a PDF statement, Excel or CSV.",
            ))
        }
        val dumps = paths.mapNotNull(ocr)
        r.local += names to if (dumps.isEmpty()) Outcome.Failed(tr("Görüntü açılamadı.", "Could not open the image.")) else DocumentReader.fromImageDumps(dumps, today)
    }

    /** Çok sayıda görüntü parçalar hâlinde gönderilir (tek istekte en fazla [MAX_IMAGES]). */
    private suspend fun readImagesWithAi(ai: AiService, name: String, parts: List<OpenRouter.Part.Image>, today: LocalDate, r: Results): Boolean =
        parts.chunked(MAX_IMAGES).all { chunk -> tryAi(ai, name, DocumentAi.Input.Images(chunk), today, r) }

    private suspend fun tryAi(ai: AiService, name: String, input: DocumentAi.Input, today: LocalDate, r: Results): Boolean = try {
        val reading = DocumentAi.read(ai.transport, input, today)
        ai.record(reading.costUsd)
        r.ai += name to reading
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val why = if (e is AiException) e.message else (e.message ?: e.toString())
        r.notes += tr("$name yapay zekâyla okunamadı ($why); cihazdaki okuyucu kullanıldı.", "$name could not be read with AI ($why); the on-device reader was used.")
        false
    }

    /**
     * Sonuçları uygular: ekstreler kaydedilir, önizleme isteyenler sırayla pencerede açılır (güncel hareketlerin
     * hepsi tek pencerede), geri kalanı ve hatalar tek bildirimde özetlenir.
     */
    private fun present(state: AppState, r: Results) {
        val errors = r.local.mapNotNull { (n, o) -> (o as? Outcome.Failed)?.let { "$n: ${it.message}" } }.toMutableList()
        errors += r.notes
        val dialogs = mutableListOf<Dialog>()
        val recents = r.local.flatMap { (_, o) -> (o as? Outcome.Recent)?.results.orEmpty() }.toMutableList()
        val receipts = mutableListOf<DocumentAi.Tx>()
        val raws = r.local.mapNotNull { (_, o) -> (o as? Outcome.Statement)?.raw }.toMutableList()
        var accountRows = 0
        val merchants = mutableMapOf<String, String>()
        for ((name, reading) in r.ai) {
            merchants += reading.merchants
            reading.statement?.let { st ->
                // Toplam tutmuyorsa ya da eksik alan varsa önce gösterilir; tutanlar doğrudan kaydedilir
                if (reading.check?.ok == false || reading.warnings.isNotEmpty()) dialogs += Dialog.AiStatement(name, reading)
                else raws += StoredStatementParser.write(st)
            }
            if (reading.cardActivity.isNotEmpty()) recents += ScreenshotResult(reading.bank, reading.cardLast4, reading.cardActivity)
            accountRows += reading.accountActivity.size
            receipts += reading.receipts
            if (reading.isEmpty) errors += when (reading.type) {
                DocumentAi.DocType.BALANCE -> tr("$name: bakiye özeti, eklenecek işlem yok", "$name: balance summary, no transactions to add")
                else -> tr("$name: belgede işlem bulunamadı", "$name: no transactions found in the document")
            }
        }
        state.applyMerchantNames(merchants)

        val saved = if (raws.isEmpty()) emptyList() else runCatching {
            (state.store as? PayloadStore)?.restoreAll(raws)
                ?: raws.map { raw -> runCatching { state.store.restore(raw) ?: error(tr("ekstre kaydedilemedi", "statement could not be saved")) } }
        }.getOrElse { e -> errors += (e.message ?: e.toString()); emptyList() }
        saved.forEach { s -> s.exceptionOrNull()?.let { errors += (it.message ?: it.toString()) } }
        val ok: List<CardStatement> = saved.mapNotNull { it.getOrNull() }
        state.addAll(ok)

        if (recents.isNotEmpty()) dialogs += Dialog.ScreenshotImport(recents, fromFile = r.local.none { (n, _) -> n == tr("Görüntü", "Image") } && r.ai.isEmpty())
        val tables = r.local.mapNotNull { (n, o) -> (o as? Outcome.Table)?.let { n to it } }
        tables.firstOrNull()?.let { (n, t) -> dialogs += Dialog.CsvImport(n, t.csv, t.note) }
        if (receipts.isNotEmpty()) dialogs += Dialog.Receipts(receipts)
        val waiting = tables.drop(1).map { it.first }
        if (waiting.isNotEmpty()) errors += tr(
            "${waiting.joinToString(", ")}: önizleme tek tek açılır, bu dosyayı ayrıca seçin",
            "${waiting.joinToString(", ")}: previews open one at a time, choose this file again",
        )
        if (accountRows > 0) errors += tr(
            "$accountRows banka hesabı hareketi (havale, EFT, maaş, kart ödemesi) kart harcaması sayılmadı",
            "$accountRows bank account movements (transfers, salary, card payments) were not counted as card spending",
        )
        state.showDialogs(dialogs)

        val message = when {
            ok.size == 1 && errors.isEmpty() -> tr("Ekstre yüklendi: ${state.cardName(ok[0])} · ${ok[0].statementDate.monthLabel()}",
                "Statement imported: ${state.cardName(ok[0])} · ${ok[0].statementDate.monthLabel()}")
            ok.isNotEmpty() -> {
                val names = ok.joinToString(", ") { "${state.cardName(it)} (${it.statementDate.monthLabel()})" }
                if (errors.isEmpty()) tr("${ok.size} ekstre yüklendi: $names", "${ok.size} statements imported: $names")
                else tr("${ok.size} ekstre yüklendi · ${errors.joinToString("; ")}", "${ok.size} statements imported · ${errors.joinToString("; ")}")
            }
            errors.isNotEmpty() -> errors.joinToString("; ")
            else -> null
        }
        // "Okunuyor…" bildirimi sonuçla değişir; yalnızca pencere açıldıysa kapanır
        if (message != null && (dialogs.isEmpty() || errors.isNotEmpty() || ok.isNotEmpty())) state.notify(message)
        else state.notice = null
    }

    private companion object {
        const val MAX_BYTES = 32 * 1024 * 1024
        /** Modele giden PDF sınırı (OpenRouter isteği base64 ile büyür). */
        const val MAX_AI_PDF = 20 * 1024 * 1024
        /** Tek istekte gönderilen en fazla görüntü. */
        const val MAX_IMAGES = 8
        /** Küçültülmeden gönderilebilecek görüntü boyutu (modelin görüntü sınırı 5 MB). */
        const val MAX_RAW_IMAGE = 3_500_000

        fun rawImage(b: ByteArray): OpenRouter.Part.Image? {
            if (b.size > MAX_RAW_IMAGE) return null
            val mime = when {
                b.size > 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
                b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
                b.size > 12 && b.copyOfRange(8, 12).decodeToString() == "WEBP" -> "image/webp"
                b.size > 6 && b.copyOfRange(0, 3).decodeToString() == "GIF" -> "image/gif"
                else -> return null
            }
            return OpenRouter.Part.Image(b, mime)
        }
    }
}
