package erp.core.io

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Bankaların "Excel'e aktar" dosyalarını satır/sütun tablosuna çevirir. Türk bankaları bu düğmeyle dört
 * farklı şey indirebiliyor; hepsi içerikten tanınır (uzantıya güvenilmez):
 *  - .xlsx (ZIP içinde XML),
 *  - eski ikili .xls (BIFF8, OLE2 kabı içinde),
 *  - uzantısı .xls olan HTML tablosu,
 *  - Excel 2003 XML (SpreadsheetML).
 * Tarih hücreleri "gg.aa.yyyy" metnine, sayılar noktalı ondalıkla ("1234.56") metne çevrilir; tablo sonra
 * [Csv.write] ile CSV'ye dönüştürülüp CSV içe aktarımının önizlemesinden geçer.
 */
object Spreadsheet {
    class Error(message: String) : Exception(message)

    fun isXlsx(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2].toInt() == 3 && b[3].toInt() == 4
    fun isOle(b: ByteArray) = b.size > 8 && OLE_MAGIC.indices.all { b[it] == OLE_MAGIC[it] }
    private val OLE_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

    /** Metin tabanlı tablo mu (HTML ya da SpreadsheetML)? */
    fun isMarkupTable(text: String): Boolean {
        val head = text.take(4096).lowercase()
        return "<table" in head || "<html" in head || "urn:schemas-microsoft-com:office:spreadsheet" in head || ("<workbook" in head && "<row" in text.lowercase())
    }

    /** Dosyanın baytlarından tablo; tanınmazsa null. Birden çok sayfa varsa en çok satırı olanı seçilir. */
    fun read(bytes: ByteArray): List<List<String>>? = when {
        isXlsx(bytes) -> Xlsx.read(bytes)
        isOle(bytes) -> Biff.read(bytes)
        else -> TextDecode.decode(bytes).takeIf(::isMarkupTable)?.let(::readMarkup)
    }

    /** Tabloyu CSV içe aktarımının okuduğu metne çevirir. */
    fun toCsv(rows: List<List<String>>): String = Csv.write(rows.first(), rows.drop(1))

    // ── Ortak yardımcılar ──

    internal fun serialDate(v: Double): String? {
        if (v < 1 || v > 80_000) return null
        val d = LocalDate(1899, 12, 30).plus(DatePeriod(days = v.toInt()))
        return "${d.day.toString().padStart(2, '0')}.${(d.month.ordinal + 1).toString().padStart(2, '0')}.${d.year}"
    }

    /** Sayıyı bilimsel gösterim olmadan yazar: tam sayıysa ondalıksız, değilse iki haneli ("1234.50"). */
    internal fun number(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return ""
        val cents = kotlin.math.round(v * 100).toLong()
        if (cents % 100 == 0L && kotlin.math.abs(v - kotlin.math.round(v)) < 1e-9) return (cents / 100).toString()
        val neg = cents < 0
        val a = kotlin.math.abs(cents)
        return (if (neg) "-" else "") + (a / 100) + "." + (a % 100).toString().padStart(2, '0')
    }

    /** Biçim kodu tarih mi (gün/ay/yıl içeriyor; tırnaklı metin ve [renk] blokları hariç)? */
    internal fun isDateFormat(id: Int, code: String?): Boolean {
        if (id in 14..22 || id in 45..47) return true
        val c = code ?: return false
        val bare = c.replace(Regex("\"[^\"]*\"|\\[[^]]*]|\\\\."), "").lowercase()
        return bare.any { it == 'd' || it == 'y' } || (bare.contains('m') && !bare.contains('0') && !bare.contains('#'))
    }

    /** Boş satır ve sütunlar atılır, satırlar aynı genişliğe getirilir. */
    internal fun tidy(rows: List<List<String>>): List<List<String>> {
        val kept = rows.map { r -> r.map { it.replace(' ', ' ').trim() } }.filter { r -> r.any { it.isNotEmpty() } }
        val width = kept.maxOfOrNull { it.size } ?: 0
        val usedCols = (0 until width).filter { c -> kept.any { it.getOrNull(c)?.isNotEmpty() == true } }
        return kept.map { r -> usedCols.map { r.getOrNull(it).orEmpty() } }
    }

    // ── HTML tablosu ve SpreadsheetML ──

    fun readMarkup(text: String): List<List<String>> {
        val lower = text.lowercase()
        val ml = "urn:schemas-microsoft-com:office:spreadsheet" in lower && "<row" in lower
        val rows = mutableListOf<MutableList<String>>()
        var row: MutableList<String>? = null
        var cell: StringBuilder? = null
        var cellType: String? = null
        val skip = setOf("script", "style", "head")
        var skipping: String? = null
        Xml.scan(text) { tag, attrs, closing, selfClosing, txt ->
            if (txt != null) { if (skipping == null) cell?.append(txt); return@scan }
            val t = tag!!.lowercase().substringAfter(':')
            if (skipping != null) { if (closing && t == skipping) skipping = null; return@scan }
            if (!closing && !selfClosing && t in skip) { skipping = t; return@scan }
            when {
                t == "tr" || (ml && t == "row") -> if (!closing) { row = mutableListOf<String>().also { rows += it } } else row = null
                t == "td" || t == "th" || (ml && t == "cell") -> {
                    if (!closing) {
                        val r = row ?: mutableListOf<String>().also { rows += it; row = it }
                        if (ml) {
                            // ss:Index: atlanan boş hücrelerden sonraki sütun (1'den)
                            Xml.attr(attrs, "Index")?.toIntOrNull()?.let { idx -> while (r.size < idx - 1) r += "" }
                        } else {
                            // colspan'li başlıkta sütunlar kaymasın
                            val span = Xml.attr(attrs, "colspan")?.toIntOrNull()?.coerceIn(1, 50) ?: 1
                            repeat(span - 1) { r += "" }
                        }
                        cell = StringBuilder(); cellType = null
                        if (selfClosing) { r += ""; cell = null }
                    } else {
                        val v = cell?.toString()?.let { TrTextSpace.squash(it) }.orEmpty()
                        row?.add(if (ml && cellType == "DateTime") isoToTr(v) else v)
                        cell = null
                    }
                }
                ml && t == "data" && !closing -> cellType = Xml.attr(attrs, "Type")
                t == "br" || t == "p" || t == "div" -> cell?.append(' ')
            }
        }
        return tidy(rows)
    }

    private fun isoToTr(v: String): String {
        val m = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(v) ?: return v
        return "${m.groupValues[3]}.${m.groupValues[2]}.${m.groupValues[1]}"
    }

    private object TrTextSpace {
        fun squash(s: String) = s.replace(Regex("""\s+"""), " ").trim()
    }

    // ── .xlsx ──

    private object Xlsx {
        fun read(bytes: ByteArray): List<List<String>> {
            val zip = ZipReader(bytes)
            fun text(name: String) = zip.read(name)?.decodeToString()
            val shared = text("xl/sharedStrings.xml")?.let(::sharedStrings).orEmpty()
            val dateStyles = text("xl/styles.xml")?.let(::dateStyles).orEmpty()
            val sheets = zip.names.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted()
            if (sheets.isEmpty()) throw Error("Excel dosyasında sayfa yok")
            return sheets.map { sheet(text(it)!!, shared, dateStyles) }.maxBy { it.size }
        }

        private fun sharedStrings(xml: String): List<String> {
            val out = mutableListOf<String>()
            var sb: StringBuilder? = null
            var inT = false
            var inPhonetic = false
            Xml.scan(xml) { tag, _, closing, selfClosing, txt ->
                if (txt != null) { if (inT && !inPhonetic) sb?.append(txt); return@scan }
                when (tag) {
                    "si" -> if (!closing) sb = StringBuilder().also { if (selfClosing) { out += ""; sb = null } } else { out += sb.toString(); sb = null }
                    "t" -> inT = !closing && !selfClosing
                    "rPh" -> inPhonetic = !closing && !selfClosing
                }
            }
            return out
        }

        /** Tarih biçimli hücre stillerinin (cellXfs sırası) kümesi. */
        private fun dateStyles(xml: String): Set<Int> {
            val custom = mutableMapOf<Int, String>()
            val xfFormats = mutableListOf<Int>()
            var inCellXfs = false
            Xml.scan(xml) { tag, attrs, closing, selfClosing, txt ->
                if (txt != null) return@scan
                when (tag) {
                    "numFmt" -> if (!closing) Xml.attr(attrs, "numFmtId")?.toIntOrNull()?.let { custom[it] = Xml.attr(attrs, "formatCode").orEmpty() }
                    "cellXfs" -> inCellXfs = !closing && !selfClosing
                    "xf" -> if (inCellXfs && !closing) xfFormats += Xml.attr(attrs, "numFmtId")?.toIntOrNull() ?: 0
                }
            }
            return xfFormats.withIndex().filter { (_, id) -> isDateFormat(id, custom[id]) }.map { it.index }.toSet()
        }

        private fun colIndex(ref: String): Int {
            var c = 0
            for (ch in ref) { if (!ch.isLetter()) break; c = c * 26 + (ch.uppercaseChar() - 'A' + 1) }
            return c - 1
        }

        private fun sheet(xml: String, shared: List<String>, dateStyles: Set<Int>): List<List<String>> {
            val rows = mutableListOf<MutableList<String>>()
            var row: MutableList<String>? = null
            var col = 0; var type = ""; var style = 0
            var value: StringBuilder? = null
            var inValue = false
            fun put(v: String) {
                val r = row ?: return
                while (r.size < col) r += ""
                if (r.size == col) r += v else r[col] = v
            }
            Xml.scan(xml) { tag, attrs, closing, selfClosing, txt ->
                if (txt != null) { if (inValue) value?.append(txt); return@scan }
                when (tag) {
                    "row" -> if (!closing) { row = mutableListOf<String>().also { rows += it }; col = 0 } else row = null
                    "c" -> if (!closing) {
                        val r = Xml.attr(attrs, "r")
                        col = if (r != null) colIndex(r) else (row?.size ?: 0)
                        type = Xml.attr(attrs, "t").orEmpty()
                        style = Xml.attr(attrs, "s")?.toIntOrNull() ?: 0
                        value = StringBuilder()
                        if (selfClosing) value = null
                    } else {
                        val raw = value?.toString().orEmpty()
                        value = null
                        put(when (type) {
                            "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                            "inlineStr", "str", "e" -> raw
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> raw.trim().toDoubleOrNull()?.let { d ->
                                if (style in dateStyles) serialDate(d) ?: number(d) else number(d)
                            } ?: raw
                        })
                    }
                    "v", "t" -> inValue = !closing && !selfClosing
                }
            }
            return tidy(rows)
        }
    }

    // ── İkili .xls (BIFF8) ──

    private object Biff {
        private fun u16(b: ByteArray, p: Int) = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
        private fun u32(b: ByteArray, p: Int) = u16(b, p) or (u16(b, p + 2) shl 16)
        private fun f64(b: ByteArray, p: Int): Double {
            var bits = 0L
            for (i in 7 downTo 0) bits = (bits shl 8) or (b[p + i].toLong() and 0xFF)
            return Double.fromBits(bits)
        }

        /** OLE2 (Compound File) kabından "Workbook" akışı. */
        private fun workbookStream(f: ByteArray): ByteArray {
            val secSize = 1 shl u16(f, 30)
            val miniSize = 1 shl u16(f, 32)
            fun sector(n: Int) = 512 + n * secSize
            val difat = mutableListOf<Int>()
            for (i in 0 until 109) difat += u32(f, 76 + i * 4)
            var difatSec = u32(f, 68)
            var guard = 0
            while (difatSec >= 0 && difatSec != -2 && guard++ < 10_000) {
                val p = sector(difatSec)
                if (p + secSize > f.size) break
                for (i in 0 until secSize / 4 - 1) difat += u32(f, p + i * 4)
                difatSec = u32(f, p + secSize - 4)
            }
            val fat = mutableListOf<Int>()
            difat.filter { it >= 0 }.forEach { s -> val p = sector(s); if (p + secSize <= f.size) for (i in 0 until secSize / 4) fat += u32(f, p + i * 4) }
            fun chain(start: Int, src: (Int) -> Int, next: List<Int>, size: Int): ByteArray {
                val out = mutableListOf<ByteArray>()
                var s = start; var g = 0
                while (s >= 0 && g++ < 1_000_000) {
                    val p = src(s)
                    if (p < 0 || p + size > f.size) break
                    out += f.copyOfRange(p, p + size)
                    s = next.getOrNull(s) ?: break
                }
                val all = ByteArray(out.sumOf { it.size })
                var o = 0; out.forEach { it.copyInto(all, o); o += it.size }
                return all
            }
            val dir = chain(u32(f, 48), ::sector, fat, secSize)
            data class DirEntry(val name: String, val type: Int, val start: Int, val size: Int)
            val entries = (0 until dir.size / 128).map { i ->
                val p = i * 128
                val nameLen = u16(dir, p + 64).coerceIn(0, 64)
                val name = (0 until (nameLen / 2 - 1).coerceAtLeast(0)).map { Char(u16(dir, p + it * 2)) }.joinToString("")
                DirEntry(name, dir[p + 66].toInt(), u32(dir, p + 116), u32(dir, p + 120))
            }
            val wb = entries.firstOrNull { it.type == 2 && (it.name.equals("Workbook", true) || it.name.equals("Book", true)) }
                ?: throw Error("Excel dosyasında çalışma kitabı yok")
            val cutoff = u32(f, 56)
            val stream = if (wb.size >= cutoff) chain(wb.start, ::sector, fat, secSize)
            else {
                val root = entries.first { it.type == 5 }
                val miniStream = chain(root.start, ::sector, fat, secSize)
                val miniFat = chain(u32(f, 60), ::sector, fat, secSize).let { b -> (0 until b.size / 4).map { u32(b, it * 4) } }
                val out = mutableListOf<ByteArray>()
                var s = wb.start; var g = 0
                while (s >= 0 && g++ < 1_000_000) {
                    val p = s * miniSize
                    if (p + miniSize > miniStream.size) break
                    out += miniStream.copyOfRange(p, p + miniSize)
                    s = miniFat.getOrNull(s) ?: break
                }
                ByteArray(out.sumOf { it.size }).also { all -> var o = 0; out.forEach { it.copyInto(all, o); o += it.size } }
            }
            return stream.copyOf(minOf(wb.size, stream.size))
        }

        private class Rec(val id: Int, val data: ByteArray, val offset: Int)

        private fun records(s: ByteArray, from: Int = 0): Sequence<Rec> = sequence {
            var p = from
            while (p + 4 <= s.size) {
                val id = u16(s, p); val len = u16(s, p + 2)
                if (p + 4 + len > s.size) break
                yield(Rec(id, s.copyOfRange(p + 4, p + 4 + len), p))
                p += 4 + len
            }
        }

        /** CONTINUE kayıtlarına bölünmüş SST'yi okumak için parçalı okuyucu. */
        private class Segments(val parts: List<ByteArray>) {
            var part = 0; var pos = 0
            fun ensure() { while (part < parts.size && pos >= parts[part].size) { part++; pos = 0 } }
            fun byte(): Int { ensure(); if (part >= parts.size) throw Error("Bozuk Excel metin tablosu"); return parts[part][pos++].toInt() and 0xFF }
            fun u16() = byte() or (byte() shl 8)
            fun u32() = u16() or (u16() shl 16)
            fun skip(n: Int) { repeat(n) { byte() } }
            fun string(): String {
                val cch = u16()
                var flags = byte()
                val runs = if (flags and 0x08 != 0) u16() else 0
                val ext = if (flags and 0x04 != 0) u32() else 0
                val sb = StringBuilder(cch)
                var wide = flags and 1 != 0
                var left = cch
                while (left > 0) {
                    if (pos >= (parts.getOrNull(part)?.size ?: 0)) {
                        // Karakterler CONTINUE'ya taşarsa yeni parça kendi sıkıştırma bayrağıyla başlar
                        part++; pos = 0
                        if (part >= parts.size) break
                        flags = byte(); wide = flags and 1 != 0
                    }
                    sb.append(if (wide) Char(u16()) else Char(byte()))
                    left--
                }
                skip(runs * 4 + ext)
                return sb.toString()
            }
        }

        private fun shortString(d: ByteArray, p: Int): String {
            val cch = u16(d, p); val wide = d[p + 2].toInt() and 1 != 0
            return (0 until cch).map { i -> if (wide) Char(u16(d, p + 3 + i * 2)) else Char(d[p + 3 + i].toInt() and 0xFF) }.joinToString("")
        }

        private fun rk(v: Int): Double {
            val div = v and 1 != 0
            val d = if (v and 2 != 0) (v shr 2).toDouble() else Double.fromBits((v.toLong() and 0xFFFFFFFCL) shl 32)
            return if (div) d / 100 else d
        }

        fun read(bytes: ByteArray): List<List<String>> {
            val s = workbookStream(bytes)
            val all = records(s).toList()
            // Sayfaların yerleri, metin tablosu ve hücre biçimleri kitabın başındaki genel bölümde
            val sst = mutableListOf<String>()
            val formats = mutableMapOf<Int, String>()
            val xfFormat = mutableListOf<Int>()
            val sheetOffsets = mutableListOf<Int>()
            var i = 0
            while (i < all.size) {
                val r = all[i]
                when (r.id) {
                    0x00FC -> {
                        val parts = mutableListOf(r.data)
                        var j = i + 1
                        while (j < all.size && all[j].id == 0x003C) { parts += all[j].data; j++ }
                        val seg = Segments(parts)
                        seg.skip(4)
                        val n = seg.u32()
                        try { repeat(n) { sst += seg.string() } } catch (_: Error) { /* kesik metin tablosu: okunabilenler kalır */ }
                        i = j - 1
                    }
                    0x041E -> formats[u16(r.data, 0)] = runCatching { shortString(r.data, 2) }.getOrDefault("")
                    0x00E0 -> xfFormat += u16(r.data, 2)
                    0x0085 -> if (r.data.size > 5 && r.data[5].toInt() == 0) sheetOffsets += u32(r.data, 0)
                    0x000A -> if (sheetOffsets.isNotEmpty() || sst.isNotEmpty()) { i = all.size; continue }
                }
                i++
            }
            fun cellText(xf: Int, v: Double): String {
                val fmt = xfFormat.getOrNull(xf) ?: 0
                return if (isDateFormat(fmt, formats[fmt])) serialDate(v) ?: number(v) else number(v)
            }
            val sheets = sheetOffsets.ifEmpty { listOf(0) }.map { off ->
                val grid = mutableMapOf<Int, MutableMap<Int, String>>()
                fun put(r: Int, c: Int, v: String) { grid.getOrPut(r) { mutableMapOf() }[c] = v }
                var pendingString: Pair<Int, Int>? = null
                for (r in records(s, off)) {
                    val d = r.data
                    when (r.id) {
                        0x00FD -> put(u16(d, 0), u16(d, 2), sst.getOrNull(u32(d, 6)).orEmpty())
                        0x0203 -> put(u16(d, 0), u16(d, 2), cellText(u16(d, 4), f64(d, 6)))
                        0x027E -> put(u16(d, 0), u16(d, 2), cellText(u16(d, 4), rk(u32(d, 6))))
                        0x00BD -> {
                            val row = u16(d, 0); val first = u16(d, 2)
                            val count = (d.size - 6) / 6
                            for (k in 0 until count) put(row, first + k, cellText(u16(d, 4 + k * 6), rk(u32(d, 6 + k * 6))))
                        }
                        0x0204 -> put(u16(d, 0), u16(d, 2), runCatching { shortString(d, 6) }.getOrDefault(""))
                        0x0006 -> {
                            val row = u16(d, 0); val col = u16(d, 2)
                            if (u16(d, 12) == 0xFFFF) { if (d[6].toInt() == 0) pendingString = row to col }
                            else put(row, col, cellText(u16(d, 4), f64(d, 6)))
                        }
                        0x0207 -> pendingString?.let { (row, col) -> put(row, col, runCatching { shortString(d, 0) }.getOrDefault("")); pendingString = null }
                        0x000A -> break
                    }
                }
                val maxRow = grid.keys.maxOrNull() ?: -1
                tidy((0..maxRow).map { r -> grid[r]?.let { cells -> (0..(cells.keys.maxOrNull() ?: -1)).map { cells[it].orEmpty() } } ?: emptyList() })
            }
            return sheets.maxByOrNull { it.size } ?: emptyList()
        }
    }
}

/** Basit XML/HTML tarayıcı: etiketleri ve aradaki metni sırayla verir (yalnızca tablo okumak için yeterli). */
internal object Xml {
    private val TAG = Regex("""<(/?)([A-Za-z_][\w:.-]*)((?:[^>"']|"[^"]*"|'[^']*')*?)(/?)>""")

    fun scan(text: String, onEvent: (tag: String?, attrs: String, closing: Boolean, selfClosing: Boolean, text: String?) -> Unit) {
        var p = 0
        while (p < text.length) {
            val lt = text.indexOf('<', p)
            if (lt < 0) { onEvent(null, "", false, false, decode(text.substring(p))); break }
            if (lt > p) onEvent(null, "", false, false, decode(text.substring(p, lt)))
            when {
                text.startsWith("<!--", lt) -> { val e = text.indexOf("-->", lt); p = if (e < 0) text.length else e + 3; continue }
                text.startsWith("<![CDATA[", lt) -> {
                    val e = text.indexOf("]]>", lt)
                    onEvent(null, "", false, false, text.substring(lt + 9, if (e < 0) text.length else e))
                    p = if (e < 0) text.length else e + 3; continue
                }
                text.startsWith("<?", lt) || text.startsWith("<!", lt) -> { val e = text.indexOf('>', lt); p = if (e < 0) text.length else e + 1; continue }
            }
            val m = TAG.matchAt(text, lt)
            if (m == null) { onEvent(null, "", false, false, "<"); p = lt + 1; continue }
            onEvent(m.groupValues[2].substringAfter(':'), m.groupValues[3], m.groupValues[1] == "/", m.groupValues[4] == "/", null)
            p = m.range.last + 1
        }
    }

    fun attr(attrs: String, name: String): String? =
        Regex("""(?:^|[\s:])$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(attrs)
            ?.let { m -> decode(m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }) }

    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

    fun decode(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let(::codePoint) ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let(::codePoint) ?: m.value
            else -> NAMED[e.lowercase()] ?: m.value
        }
    }

    private fun codePoint(cp: Int): String = when {
        cp < 0x10000 -> Char(cp).toString()
        cp <= 0x10FFFF -> { val v = cp - 0x10000; charArrayOf(Char(0xD800 + (v shr 10)), Char(0xDC00 + (v and 0x3FF))).concatToString() }
        else -> ""
    }
}

/** Dosya baytlarını metne çevirir: BOM'a göre UTF-16/UTF-8, geçerli UTF-8 değilse Windows-1254 (Türk bankaları). */
object TextDecode {
    private val CP1254_HIGH = charArrayOf(
        '€', '\u0081', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹', 'Œ', '\u008D', '\u008E', '\u008F',
        '\u0090', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ', '\u009D', '\u009E', 'Ÿ',
    )

    fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return utf16(b, 2, little = true)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return utf16(b, 2, little = false)
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return b.decodeToString(3, b.size)
        return runCatching { b.decodeToString(throwOnInvalidSequence = true) }.getOrElse { cp1254(b) }
    }

    private fun utf16(b: ByteArray, from: Int, little: Boolean): String {
        val sb = StringBuilder((b.size - from) / 2)
        var i = from
        while (i + 1 < b.size) {
            val lo = b[i].toInt() and 0xFF; val hi = b[i + 1].toInt() and 0xFF
            sb.append(Char(if (little) lo or (hi shl 8) else hi or (lo shl 8)))
            i += 2
        }
        return sb.toString()
    }

    fun cp1254(b: ByteArray): String {
        val sb = StringBuilder(b.size)
        for (x in b) {
            val c = x.toInt() and 0xFF
            sb.append(when (c) {
                in 0x80..0x9F -> CP1254_HIGH[c - 0x80]
                0xD0 -> 'Ğ'; 0xDD -> 'İ'; 0xDE -> 'Ş'; 0xF0 -> 'ğ'; 0xFD -> 'ı'; 0xFE -> 'ş'
                else -> Char(c)
            })
        }
        return sb.toString()
    }
}
