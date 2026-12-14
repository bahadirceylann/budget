package erp.core.parse

import erp.core.model.Bank
import erp.core.model.ForeignAmount
import erp.core.model.Installment
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.text.TrText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * Görüntüde okunan bir metin parçası. Koordinatlar görüntü boyutuna göre 0–1 arasıdır,
 * başlangıç sol üst köşedir (iPhone'da Vision'ın verdiği kutular bu biçime çevrilir).
 */
data class OcrText(val x: Double, val y: Double, val w: Double, val h: Double, val text: String) {
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    val bottom get() = y + h

    companion object {
        /** Satır başına "x<TAB>y<TAB>w<TAB>h<TAB>metin" biçimindeki dökümü okur. */
        fun parseDump(dump: String): List<OcrText> = dump.lineSequence().mapNotNull { line ->
            val p = line.split('\t', limit = 5)
            if (p.size < 5) return@mapNotNull null
            val n = p.take(4).map { it.trim().toDoubleOrNull() ?: return@mapNotNull null }
            OcrText(n[0], n[1], n[2], n[3], p[4].trim()).takeIf { it.text.isNotEmpty() }
        }.toList()
    }
}

/** Bir ekran görüntüsünden okunanlar. */
data class ScreenshotResult(val bank: Bank?, val cardLast4: String?, val transactions: List<StatementTransaction>)

/**
 * Banka uygulamalarının "hesap / kart hareketleri" ekran görüntülerinden işlem okur.
 *
 * Yöntem bankadan bağımsızdır: soldaki tarih sütunu (tek parça "03/12/2026", alt alta "21 / Kas / 2026",
 * ya da "Bugün", "1 Aralık Salı" gibi bir başlık) işlemlerin çapasıdır.
 * - Tarihle aynı hizada tutar varsa her tarih tek işlemdir: görüntü çapalar arasındaki orta noktalardan
 *   satırlara bölünür ve her satırdaki tutar, taksit bilgisi ve açıklama birlikte okunur.
 * - Tarihin hizasında tutar yoksa tarih bir başlıktır: altındaki (bir sonraki tarihe kadarki) her tutar
 *   satırı ayrı bir işlemdir.
 * Tarihi olmayan tutarlar (ör. üstteki "dönem içi toplam") işlem sayılmaz.
 */
object ScreenshotParser {
    private val MONTHS = listOf("OCAK", "SUBAT", "MART", "NISAN", "MAYIS", "HAZIRAN", "TEMMUZ", "AGUSTOS", "EYLUL", "EKIM", "KASIM", "ARALIK")
    private val WEEKDAYS = listOf("PAZARTESI", "SALI", "CARSAMBA", "PERSEMBE", "CUMA", "CUMARTESI", "PAZAR")
    private val WEEKDAY_SHORT = setOf("PZT", "PTS", "SAL", "CAR", "CRS", "PER", "PRS", "CUM", "CMT", "CTS", "PAZ", "PZR")
    private const val LETTERS = "A-Za-zÇĞİÖŞÜçğıöşü"
    /** Satır başındaki tarih: "03/12/2026", "03.12.2026", "03.12.26" */
    private val NUMERIC_DATE = Regex("""^\s*(\d{1,2})[/.](\d{1,2})[/.](\d{4}|\d{2})(?!\d)""")
    private val INLINE_DATE = Regex("""^(\d{1,2})\s+([$LETTERS]{3,})\.?(?:\s+(\d{4}))?(?:\s*[,\-–]?\s*([$LETTERS]{3,}))?$""")
    private val DAY = Regex("""^\d{1,2}$""")
    private val YEAR = Regex("""^(20\d{2})$""")
    private val TIME = Regex("""^-?\s*\d{1,2}[:.]\d{2}$""")
    /** Binlik ayırıcılı ya da ayırıcısız TL tutarı; başka bir sayının ortasından başlamaz ("12345,67" → "345,67" değil). */
    private const val NUM = """(?<![\d.,])(?:\d{1,3}(?:\.\d{3})+|\d+),\d{2}(?!\d)"""
    private const val SIGN = """[+\-–−]"""
    private val AMOUNT = Regex("""($SIGN?)\s*($NUM)\s*(?:TL|TRY|₺)""")
    private val AMOUNT_PREFIX = Regex("""($SIGN?)\s*₺\s*($SIGN?)\s*($NUM)""")
    private val INSTALLMENT = Regex("""\((\d{1,2})\s*/\s*(\d{1,2})\)""")
    private val INSTALLMENT_ONLY = Regex("""^\(?\d{1,2}\s*/\s*\d{1,2}\)?$""")
    private val INSTALLMENT_TOTAL = Regex("""\((\d{1,2})\s*/\s*(\d{1,2})\s*TK\)\s*([\d.,]+)\s*TL""", RegexOption.IGNORE_CASE)
    private val FOREIGN = Regex("""\((\d{1,3}(?:[.,]\d{3})*(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s*(USD|EUR|GBP)[)\]]?""")
    private val CARD_PREFIX = Regex("""^Kredi\s*kart[ıi]\s*-\s*""", RegexOption.IGNORE_CASE)
    private val TRAILING_TIME = Regex("""\s*-?\s*\d{1,2}:\d{2}\s*$""")
    private val LAST4 = Regex("""(?:[*•●·∙]{2,}|X{4})[\s*•●·∙X]*(\d{4})\b""")
    private val REFUND_MARK = Regex("""\((?:İ|I|i|l|ı)ade\)""")

    /** Aynı satır sayılan iki parçanın dikey merkezleri arasındaki en büyük fark (görüntü yüksekliğine oranla). */
    private const val SAME_LINE = 0.012

    private fun month(token: String): Int? {
        val t = TrText.fold(token).filter { it.isLetter() }
        if (t.length < 3) return null
        val i = MONTHS.indexOfFirst { it.startsWith(t) }
        return if (i >= 0) i + 1 else null
    }

    private fun isWeekday(token: String): Boolean {
        val t = TrText.fold(token).filter { it.isLetter() }
        return t.length >= 3 && (t in WEEKDAY_SHORT || WEEKDAYS.any { it.startsWith(t) })
    }

    /** [rest]: tarihle aynı parçada okunan geri kalan metin (ör. "03.12.2026 MIGROS 120,50 TL"). */
    private class Anchor(val date: LocalDate, val parts: List<OcrText>, val rest: OcrText? = null) {
        val top = parts.minOf { it.y }
        val bottom = parts.maxOf { it.bottom }
        val center get() = (top + bottom) / 2
    }

    /** Yılı yazmayan tarihlerde, bugünden ileri düşmeyen en yakın yıl. İleri tarihler (ör. son ödeme günü) işlem değildir. */
    private fun dateOf(day: Int, month: Int, year: Int?, today: LocalDate): LocalDate? = runCatching {
        val limit = today.plus(DatePeriod(days = 2))
        if (year != null) return@runCatching LocalDate(if (year < 100) 2000 + year else year, month, day).takeIf { it <= limit }
        val d = LocalDate(today.year, month, day)
        if (d > limit) LocalDate(today.year - 1, month, day) else d
    }.getOrNull()

    private fun anchors(items: List<OcrText>, today: LocalDate): List<Anchor> {
        val out = mutableListOf<Anchor>()
        val used = mutableSetOf<OcrText>()
        for (it in items.sortedBy { it.y }) {
            if (it in used || it.x > 0.35) continue
            NUMERIC_DATE.find(it.text)?.let { m ->
                val (d, mo, y) = m.destructured
                val rest = it.text.substring(m.range.last + 1).trim()
                    .takeIf { s -> s.any { c -> c.isLetterOrDigit() } }?.let { s -> it.copy(text = s) }
                dateOf(d.toInt(), mo.toInt(), y.toInt(), today)?.let { date -> out += Anchor(date, listOf(it), rest) }
                used += it
            }
            if (it in used) continue
            when (TrText.fold(it.text).filter { c -> c.isLetterOrDigit() }) {
                "BUGUN" -> { out += Anchor(today, listOf(it)); used += it; continue }
                "DUN" -> { out += Anchor(today.minus(DatePeriod(days = 1)), listOf(it)); used += it; continue }
            }
            INLINE_DATE.find(it.text.trim())?.let { m ->
                val mo = month(m.groupValues[2]) ?: return@let
                if (m.groupValues[4].isNotEmpty() && !isWeekday(m.groupValues[4])) return@let
                dateOf(m.groupValues[1].toInt(), mo, m.groupValues[3].toIntOrNull(), today)?.let { date -> out += Anchor(date, listOf(it)) }
                used += it
            }
            if (it in used || !DAY.matches(it.text.trim())) continue
            // Alt alta yazılmış tarih: gün, altında ay, isteğe bağlı yıl ya da saat
            val below = { ref: OcrText -> items.filter { o -> o !in used && o != ref && o.y > ref.y && o.y - ref.bottom < 0.03 && kotlin.math.abs(o.cx - ref.cx) < 0.06 }.minByOrNull { o -> o.y } }
            val m = below(it) ?: continue
            val mo = month(m.text) ?: continue
            val parts = mutableListOf(it, m)
            var year: Int? = null
            below(m)?.let { n ->
                YEAR.find(n.text.trim())?.let { y -> year = y.groupValues[1].toInt(); parts += n }
                    ?: if (TIME.matches(n.text.trim())) parts += n else Unit
            }
            dateOf(it.text.trim().toInt(), mo, year, today)?.let { date -> out += Anchor(date, parts) }
            used += parts
        }
        return out.sortedBy { it.center }
    }

    private val OTHER_BANKS = listOf(
        "AKBANK", "AXESS", "WINGS", "YAPI KREDI", "WORLDCARD", "QNB", "FINANSBANK", "CARDFINANS", "ZIRAAT", "BANKKART",
        "HALKBANK", "PARAF", "VAKIFBANK", "DENIZBANK", "TEB", "ING", "HSBC", "KUVEYT", "ALBARAKA", "SEKERBANK", "ODEABANK", "FIBABANKA",
    ).map { Regex("""\b${it.replace(" ", "\\s*")}\b""") }

    /**
     * Önce bankaya özgü adlar ("MaxiPuan", "Garanti", "Enpara"); bulunamazsa ve başka bir bankanın adı da
     * görünmüyorsa ekran başlıkları ("Kart Hareketleri", "Bonus"…). Başlıklar birden çok bankada geçebildiği için
     * başka banka adı varken tahmin yapılmaz: yanlış karta eklemektense kartı kullanıcı seçer.
     */
    fun detectBank(items: List<OcrText>): Bank? {
        val all = TrText.fold(items.joinToString("\n") { it.text })
        return when {
            "MAXIPUAN" in all || "MAXIMUM" in all || "IS BANKASI" in all || "ISBANK" in all -> Bank.ISBANK
            "GARANTI" in all -> Bank.GARANTI
            "ENPARA" in all -> Bank.ENPARA
            OTHER_BANKS.any { it.containsMatchIn(all) } -> null
            "KART HAREKETLERI" in all -> Bank.ISBANK
            "BONUS" in all || "GERCEKLESEN HAREKETLER" in all -> Bank.GARANTI
            "SON ISLEMLERIM" in all || Regex("""KREDI\s*KARTI\s*-""").containsMatchIn(all) -> Bank.ENPARA
            else -> null
        }
    }

    /** Kazanılan puan satırı ("Kazanılan MaxiPuan: 0,01", "Kazanılan Bonus: 2,50 TL"): tutar ya da açıklama değildir. */
    private fun isReward(o: OcrText) = TrText.fold(o.text).let { "PUAN" in it || "KAZAN" in it }

    /** [sign]: '+', '-' ya da işaretsizse null. */
    private class Amount(val sign: Char?, val value: Money, val rest: String)

    private fun signOf(s: String): Char? = when (s) { "+" -> '+'; "" -> null; else -> '-' }

    /** Parçadaki işlem tutarı; taksitli işlemin toplam tutarı ("(2/4 TK) 1.600,00 TL") sayılmaz. */
    private fun amountIn(o: OcrText): Amount? {
        if (isReward(o)) return null
        val text = INSTALLMENT_TOTAL.replace(o.text, " ")
        AMOUNT.find(text)?.let { m ->
            return Amount(signOf(m.groupValues[1]), Money.parseTr(m.groupValues[2]), text.removeRange(m.range))
        }
        AMOUNT_PREFIX.find(text)?.let { m ->
            return Amount(signOf(m.groupValues[1]) ?: signOf(m.groupValues[2]), Money.parseTr(m.groupValues[3]), text.removeRange(m.range))
        }
        return null
    }

    fun parse(items: List<OcrText>, today: LocalDate): ScreenshotResult {
        val anchors = anchors(items, today)
        val last4 = items.firstNotNullOfOrNull { LAST4.find(it.text)?.groupValues?.get(1) }
        if (anchors.isEmpty()) return ScreenshotResult(detectBank(items), last4, emptyList())
        val anchorParts = anchors.flatMap { it.parts }.toSet()
        val pool = joinWrappedAmounts(items.filter { it !in anchorParts } + anchors.mapNotNull { it.rest })
        val amountItems = pool.filter { amountIn(it) != null }
        // Tarih başlığı: hizasında tutar yok ya da hizasındaki tutar günün toplamı ve hareketler altta, bir sonraki tarihten önce
        val header = anchors.mapIndexed { i, a ->
            val next = anchors.getOrNull(i + 1)?.top ?: Double.MAX_VALUE
            amountItems.none { it.cy >= a.top - 0.005 && it.cy <= a.bottom + 0.005 } ||
                amountItems.any { it.cy > a.bottom + 0.005 && it.bottom < next }
        }

        val centers = anchors.map { it.center }
        val gaps = centers.zipWithNext { a, b -> b - a }.sorted()
        val spacing = gaps.getOrNull(gaps.size / 2) ?: 0.1
        // En üst ve en alt satırda komşu yalnızca bir yanda: o yandaki aralık (ve ortanca aralık) kadar pay bırakılır,
        // böylece üstteki başlık ve toplam satırları ilk işleme karışmaz
        val lo = anchors.mapIndexed { i, a -> if (i == 0) a.center - minOf(spacing, centers.getOrNull(1)?.minus(a.center) ?: spacing) / 2 else (centers[i - 1] + a.center) / 2 }
        val hi = anchors.mapIndexed { i, a -> if (i == anchors.lastIndex) a.center + minOf(spacing, centers.getOrNull(i - 1)?.let { a.center - it } ?: spacing) / 2 else (a.center + centers[i + 1]) / 2 }

        val rows = anchors.flatMapIndexed { i, a ->
            if (!header[i]) {
                val block = pool.filter { it.cy >= lo[i] && it.cy < hi[i] }.sortedWith(compareBy({ it.y }, { it.x }))
                listOfNotNull(row(a.date, block))
            } else {
                val end = when {
                    i == anchors.lastIndex -> Double.MAX_VALUE
                    header[i + 1] -> anchors[i + 1].top
                    else -> lo[i + 1]
                }
                headerRows(a.date, pool.filter { it.cy > a.bottom && it.cy < end })
            }
        }
        // İşaretin anlamı bankaya göre değişir: kimi harcamayı "-", iadeyi "+" gösterir; kimi harcamayı işaretsiz,
        // iade ve ödemeyi "-" ile. OCR eksiyi kaçırabildiği için tek tük işaretsiz tutar bir şey söylemez:
        // "+" yoksa ve işaretsiz tutarlar eksilerden çoksa "-" alacak (iade/ödeme) demektir.
        val signs = rows.map { it.sign }
        // Ama harcamayı "-" ile gösteren bir bankada OCR işaretleri kaçırınca da işaretsizler çoğunlukta olabilir:
        // eksi satırlar ya azınlıkta (en çok üçte bir) olmalı ya da en az yarısı iade/ödeme diye anlatılmalı.
        val minusRows = rows.filter { it.sign == '-' }
        val minusLooksCredit = minusRows.size * 3 <= rows.size || minusRows.count { it.creditWords } * 2 >= minusRows.size
        val minusIsCredit = '+' !in signs && signs.count { it == null } > minusRows.size && minusLooksCredit
        val txs = rows.map { r ->
            r.build(when (r.sign) {
                '+' -> true
                '-' -> minusIsCredit || ('+' !in signs && r.creditWords)
                else -> false
            })
        }
        return ScreenshotResult(detectBank(items), last4, txs)
    }

    private val PAYMENT_WORDS = listOf("KART ODEME", "KARTA ODEME", "OTOMATIK ODEME", "BORC ODEME", "HESAPTAN ODEME", "HESAPTAN AKTARIM", "KREDI KARTI ODEME")

    /** İşareti ekranın tamamına bakılarak yorumlanacak satır. */
    private class Row(val sign: Char?, val creditWords: Boolean, val build: (credit: Boolean) -> StatementTransaction)

    private val CURRENCY_ONLY = Regex("""^(?:TL|TRY|₺)$""")
    private val BARE_AMOUNT = Regex("""^$SIGN?\s*$NUM$""")

    /**
     * Dar sütunda alt satıra kayan para birimi ("1.000,00" altında "TL") tutarla birleştirilir;
     * tek başına duran sayı, yanında ya da altında para birimi yoksa tutar sayılmaz.
     */
    private fun joinWrappedAmounts(pool: List<OcrText>): List<OcrText> {
        val currencies = pool.filter { CURRENCY_ONLY.matches(it.text.trim()) }.toMutableList()
        val out = mutableListOf<OcrText>()
        val joined = mutableSetOf<OcrText>()
        for (o in pool) {
            if (o in currencies) continue
            val c = if (BARE_AMOUNT.matches(o.text.trim())) currencies.firstOrNull { c ->
                c !in joined && c.y >= o.y - 0.01 && c.y <= o.bottom + 0.02 && c.x >= o.x - 0.02 && c.x <= o.x + o.w + 0.1
            } else null
            if (c == null) { out += o; continue }
            joined += c
            val x = minOf(o.x, c.x); val y = minOf(o.y, c.y)
            out += OcrText(x, y, maxOf(o.x + o.w, c.x + c.w) - x, maxOf(o.bottom, c.bottom) - y, "${o.text.trim()} ${c.text.trim()}")
        }
        return out + currencies.filter { it !in joined }
    }

    /**
     * Bir tarih başlığının altındaki hareketler: her tutar satırı bir işlemin başıdır; altındaki parçalar
     * (kategori, saat, kart) bir sonraki tutar satırına kadar o işleme aittir.
     */
    private fun headerRows(date: LocalDate, region: List<OcrText>): List<Row> {
        val lines = mutableListOf<MutableList<OcrText>>()
        for (o in region.filter { amountIn(it) != null }.sortedBy { it.cy }) {
            val line = lines.lastOrNull()
            if (line != null && o.cy - line.first().cy < SAME_LINE) line += o else lines += mutableListOf(o)
        }
        if (lines.isEmpty()) return emptyList()
        val centers = lines.map { l -> l.sumOf { it.cy } / l.size }
        val gaps = centers.zipWithNext { a, b -> b - a }.sorted()
        // Sekme çubuğu gibi uzaktaki parçalar son işleme eklenmesin
        val reach = gaps.getOrNull(gaps.size / 2) ?: 0.08
        val rows = centers.map { mutableListOf<OcrText>() }
        for (o in region) {
            // Satırın açıklaması tutardan biraz yukarıda başlayabilir
            val j = centers.indexOfLast { it - 2 * SAME_LINE <= o.cy }
            if (j >= 0 && o.cy - centers[j] < reach - SAME_LINE) rows[j] += o
        }
        return rows.mapNotNull { r -> row(date, r.sortedWith(compareBy({ it.y }, { it.x }))) }
    }

    private fun row(date: LocalDate, block: List<OcrText>): Row? {
        val amountItem = block.firstOrNull { amountIn(it) != null } ?: return null
        val amount = amountIn(amountItem)!!
        val value = amount.value
        val blockText = block.joinToString(" ") { it.text }

        val inst = INSTALLMENT_TOTAL.find(blockText)
        val instSimple = INSTALLMENT.find(blockText)
        val installment = when {
            inst != null -> Installment(inst.groupValues[1].toInt(), inst.groupValues[2].toInt(),
                parseLooseNumber(inst.groupValues[3]) ?: value * inst.groupValues[2].toInt())
            instSimple != null -> Installment(instSimple.groupValues[1].toInt(), instSimple.groupValues[2].toInt(), value * instSimple.groupValues[2].toInt())
            else -> null
        }?.takeIf { it.total in 2..36 && it.current in 1..it.total }
        val foreign = FOREIGN.find(blockText)?.let { ForeignAmount(it.groupValues[1], it.groupValues[2]) }

        // Açıklama satırları: taksit, saat ve puan parçaları dışındakiler; tutar parçasının tutar dışında kalan metni de
        val textItems = block.mapNotNull { o ->
            val t = if (o === amountItem) o.copy(text = amount.rest.trim()) else o
            t.takeIf {
                t.text.any { c -> c.isLetterOrDigit() } && !CURRENCY_ONLY.matches(t.text.trim()) && !INSTALLMENT_ONLY.matches(t.text.trim()) && !TIME.matches(t.text.trim()) && !isReward(t)
            }
        }
        val lines = mutableListOf<MutableList<OcrText>>()
        for (o in textItems) {
            val line = lines.lastOrNull()
            if (line != null && kotlin.math.abs(line.first().cy - o.cy) < SAME_LINE) line += o else lines += mutableListOf(o)
        }
        val texts = lines.map { l -> clean(l.sortedBy { it.x }.joinToString(" ") { it.text }) }.filter { it.isNotEmpty() }
        val refund = REFUND_MARK.containsMatchIn(blockText) || "IADE" in TrText.fold(blockText)
        // Garanti: üst satır bankanın kategorisi ("Giyim / Aksesuar"), alt satır işyeri
        val category = texts.firstOrNull()?.takeIf { texts.size >= 2 && " / " in it }
        val description = TrText.squash((if (category != null) texts.drop(1) else texts).joinToString(" ")).ifEmpty { category ?: "?" }

        val words = TrText.fold("$description ${category ?: ""}")
        // "ODEME" tek başına yetmez: "Odeme/Aracisi/Market" gibi işyeri adlarında da geçer; kart borcu ödemesini
        // anlatan kalıplar ise alacaktır (işaretsiz harcama + eksi ödeme gösteren bankada 1'e 1 eşitlikte bile)
        val paymentWords = "ARACI" !in words && PAYMENT_WORDS.any { it in words }
        val creditWords = refund || "TESEKKUR" in words || paymentWords
        return Row(amount.sign, creditWords) { credit ->
            val signed = if (credit) -value else value
            val type = when {
                credit && refund -> TxType.REFUND
                else -> Classifier.classify(description + " " + (category ?: ""), signed)
            }
            StatementTransaction(
                date, description, signed, type, installment, foreign,
                bankCategory = category?.let { REFUND_MARK.replace(it, "").trim() },
            )
        }
    }

    private fun clean(s: String): String {
        var t = s.trim()
        t = CARD_PREFIX.replace(t, "")
        t = INSTALLMENT_TOTAL.replace(t, "")
        t = INSTALLMENT.replace(t, "")
        t = FOREIGN.replace(t, "")
        t = TRAILING_TIME.replace(t, "")
        t = t.trim().removeSuffix("-").trim()
        if (TIME.matches(t)) return ""
        return TrText.squash(t)
    }

    /** "350.94" ya da "1,101.58" ya da "1.101,58" */
    private fun parseLooseNumber(s: String): Money? = runCatching {
        val lastComma = s.lastIndexOf(','); val lastDot = s.lastIndexOf('.')
        if (lastDot > lastComma) Money.parseEn(s) else Money.parseTr(s)
    }.getOrNull()
}

/** Ekran görüntüsünden okunan hareketleri mevcut kayıtlarla karşılaştırır. */
object LiveImport {
    enum class Status { NEW, DUPLICATE, IN_STATEMENT }

    data class Candidate(val tx: StatementTransaction, val status: Status)

    private fun letters(t: StatementTransaction) = TrText.fold(t.description).filter { it.isLetterOrDigit() }

    /**
     * Aynı işlem mi: tarih ve tutar aynı, açıklama da aynı. Ekran görüntüsünde uzun açıklama kesilebildiği için
     * biri öbürünün başıysa (en az 6 harf) da aynı sayılır; "MIGROS" ile "MIGROS2" gibi farklı adlar ayrıdır.
     */
    fun same(a: StatementTransaction, b: StatementTransaction): Boolean {
        if (a.date != b.date || a.amount != b.amount) return false
        val x = letters(a); val y = letters(b)
        if (x == y) return true
        val (short, long) = if (x.length <= y.length) x to y else y to x
        return short.length >= 6 && long.startsWith(short) && !long[short.length].isDigit()
    }

    /**
     * Üst üste binen birkaç ekran görüntüsünü birleştirir. Aynı görüntüdeki eş işlemler (aynı gün iki kahve)
     * ayrı sayılır; farklı görüntülerde tekrar görünenler bir kez alınır.
     */
    fun combine(images: List<List<StatementTransaction>>): List<StatementTransaction> {
        val out = mutableListOf<StatementTransaction>()
        for (img in images) {
            // Bu görüntüde zaten eşlenenler: aynı görüntüdeki ikinci eş ayrı işlemdir
            val used = mutableSetOf<Int>()
            for (t in img) {
                val j = out.indices.firstOrNull { it !in used && same(out[it], t) }
                if (j == null) { out += t; used += out.lastIndex; continue }
                used += j
                // Bir görüntüde kesilmiş açıklama öbüründe tamsa tam olanı tut
                if (letters(t).length > letters(out[j]).length) out[j] = t
            }
        }
        return out.sortedByDescending { it.date }
    }

    /**
     * [cutoff]: kartın son ekstresinin kesim tarihi. O tarihe kadarki hareketler ekstrede sayılır.
     * [existing]: daha önce eklenmiş, henüz ekstreye girmemiş hareketler.
     */
    /** Aynı bankaya ait görüntüler: [images] seçim sırasındaki görüntü numaraları (0'dan). */
    data class ImageGroup(val images: List<Int>, val bank: Bank?, val cardLast4: String?, val transactions: List<StatementTransaction>)

    /**
     * Görüntüleri tanınan bankaya ve kart numarasına göre ayırır; tanınmayanlar tek bir grupta toplanır.
     * Kart numarası çoğu zaman yalnızca ilk görüntüde görünür: numarasız görüntü aynı bankanın kendinden önceki
     * (yoksa ilk) numaralı görüntüsüne katılır. Böylece aynı bankanın iki kartı tek karta birleşmez.
     */
    fun groupByBank(results: List<ScreenshotResult>): List<ImageGroup> {
        val firstNumber = mutableMapOf<Bank?, String>()
        results.forEach { r -> r.cardLast4?.let { if (r.bank !in firstNumber) firstNumber[r.bank] = it } }
        val current = mutableMapOf<Bank?, String>()
        val keys = results.map { r ->
            r.cardLast4?.let { current[r.bank] = it }
            r.bank to (if (r.bank == null) null else r.cardLast4 ?: current[r.bank] ?: firstNumber[r.bank])
        }
        return results.withIndex().groupBy { keys[it.index] }.map { (key, list) ->
            ImageGroup(list.map { it.index }, key.first, key.second, combine(list.map { it.value.transactions }))
        }.sortedWith(compareBy({ it.bank == null }, { it.images.first() }))
    }

    /**
     * [inStatement]: son ekstrenin işlemleri. Kesim gününden önceki hareketler ekstrede sayılır; kesim gününün
     * kendisindekiler yalnızca ekstrede gerçekten varsa (o akşamki provizyon sonraki ekstreye düşer).
     * Ekstrenin işlemleri verilmezse kesim günü de ekstrede sayılır (eski davranış).
     */
    fun plan(
        found: List<StatementTransaction>, cutoff: LocalDate?, existing: List<StatementTransaction>,
        inStatement: List<StatementTransaction>? = null,
    ): List<Candidate> {
        val left = existing.toMutableList()
        return found.map { t ->
            val j = left.indexOfFirst { same(it, t) }
            when {
                cutoff != null && (t.date < cutoff || (t.date == cutoff && (inStatement == null || inStatement.any { same(it, t) }))) ->
                    Candidate(t, Status.IN_STATEMENT)
                j >= 0 -> { left.removeAt(j); Candidate(t, Status.DUPLICATE) }
                else -> Candidate(t, Status.NEW)
            }
        }
    }
}
