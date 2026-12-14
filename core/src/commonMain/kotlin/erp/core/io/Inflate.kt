package erp.core.io

/**
 * Ham DEFLATE (RFC 1951) çözücü: .xlsx dosyaları ZIP'tir ve içleri bununla sıkıştırılır. Ortak kodda olduğu için
 * iOS, Android ve masaüstü aynı yolu kullanır. [maxBytes]'ı aşan çıktı reddedilir (zip bombası).
 */
object Inflate {
    class Error(message: String) : Exception(message)

    private class Bits(val data: ByteArray, var pos: Int) {
        var bitBuf = 0
        var bitCount = 0
        fun bit(): Int {
            if (bitCount == 0) {
                if (pos >= data.size) throw Error("Sıkıştırılmış veri beklenenden kısa")
                bitBuf = data[pos++].toInt() and 0xFF
                bitCount = 8
            }
            val b = bitBuf and 1
            bitBuf = bitBuf ushr 1
            bitCount--
            return b
        }
        fun bits(n: Int): Int {
            var v = 0
            for (i in 0 until n) v = v or (bit() shl i)
            return v
        }
        fun alignByte() { bitCount = 0 }
    }

    /** Kanonik Huffman tablosu: uzunluk başına kod sayısı ve sembollerin sıralı listesi. */
    private class Huffman(lengths: IntArray) {
        val counts = IntArray(16)
        val symbols = IntArray(lengths.size)
        init {
            lengths.forEach { counts[it]++ }
            counts[0] = 0
            val offs = IntArray(16)
            for (i in 1 until 16) offs[i] = offs[i - 1] + counts[i - 1]
            lengths.forEachIndexed { s, l -> if (l != 0) symbols[offs[l]++] = s }
        }
        fun decode(b: Bits): Int {
            var code = 0; var first = 0; var index = 0
            for (len in 1 until 16) {
                code = code or b.bit()
                val count = counts[len]
                if (code - count < first) return symbols[index + (code - first)]
                index += count; first += count
                first = first shl 1; code = code shl 1
            }
            throw Error("Bozuk sıkıştırılmış veri")
        }
    }

    private val LEN_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEN_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val CL_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    private val FIXED_LIT = Huffman(IntArray(288) { when { it < 144 -> 8; it < 256 -> 9; it < 280 -> 7; else -> 8 } })
    private val FIXED_DIST = Huffman(IntArray(30) { 5 })

    /** Büyüyen çıktı tamponu; [maxBytes]'ı aşarsa durur. */
    private class Out(initial: Int, val maxBytes: Int) {
        var buf = ByteArray(initial)
        var n = 0
        fun ensure(extra: Int) {
            if (n + extra <= buf.size) return
            if (n + extra > maxBytes) throw Error("Dosya çok büyük")
            buf = buf.copyOf(maxOf(buf.size * 2, n + extra).coerceAtMost(maxBytes))
        }
    }

    fun inflate(data: ByteArray, offset: Int = 0, maxBytes: Int = 64 * 1024 * 1024): ByteArray {
        val b = Bits(data, offset)
        val out = Out(maxOf(1024, (data.size - offset) * 4).coerceAtMost(maxBytes), maxBytes)
        do {
            val last = b.bit()
            when (b.bits(2)) {
                0 -> {
                    b.alignByte()
                    if (b.pos + 4 > data.size) throw Error("Bozuk sıkıştırılmış veri")
                    val len = (data[b.pos].toInt() and 0xFF) or ((data[b.pos + 1].toInt() and 0xFF) shl 8)
                    b.pos += 4
                    if (b.pos + len > data.size) throw Error("Bozuk sıkıştırılmış veri")
                    out.ensure(len)
                    data.copyInto(out.buf, out.n, b.pos, b.pos + len)
                    out.n += len; b.pos += len
                }
                1 -> block(b, FIXED_LIT, FIXED_DIST, out)
                2 -> {
                    val hlit = b.bits(5) + 257
                    val hdist = b.bits(5) + 1
                    val hclen = b.bits(4) + 4
                    val cl = IntArray(19)
                    for (i in 0 until hclen) cl[CL_ORDER[i]] = b.bits(3)
                    val clh = Huffman(cl)
                    val lengths = IntArray(hlit + hdist)
                    var i = 0
                    while (i < lengths.size) {
                        val sym = clh.decode(b)
                        when {
                            sym < 16 -> lengths[i++] = sym
                            else -> {
                                val (rep, v) = when (sym) {
                                    16 -> { if (i == 0) throw Error("Bozuk sıkıştırılmış veri"); (3 + b.bits(2)) to lengths[i - 1] }
                                    17 -> (3 + b.bits(3)) to 0
                                    else -> (11 + b.bits(7)) to 0
                                }
                                if (i + rep > lengths.size) throw Error("Bozuk sıkıştırılmış veri")
                                repeat(rep) { lengths[i++] = v }
                            }
                        }
                    }
                    block(b, Huffman(lengths.copyOfRange(0, hlit)), Huffman(lengths.copyOfRange(hlit, lengths.size)), out)
                }
                else -> throw Error("Bozuk sıkıştırılmış veri")
            }
        } while (last == 0)
        return out.buf.copyOf(out.n)
    }

    private fun block(b: Bits, lit: Huffman, dist: Huffman, out: Out) {
        while (true) {
            val sym = lit.decode(b)
            when {
                sym < 256 -> { out.ensure(1); out.buf[out.n++] = sym.toByte() }
                sym == 256 -> return
                else -> {
                    val li = sym - 257
                    if (li >= LEN_BASE.size) throw Error("Bozuk sıkıştırılmış veri")
                    val len = LEN_BASE[li] + b.bits(LEN_EXTRA[li])
                    val di = dist.decode(b)
                    if (di >= DIST_BASE.size) throw Error("Bozuk sıkıştırılmış veri")
                    val d = DIST_BASE[di] + b.bits(DIST_EXTRA[di])
                    if (d > out.n) throw Error("Bozuk sıkıştırılmış veri")
                    out.ensure(len)
                    val o = out.buf
                    var n = out.n
                    for (k in 0 until len) { o[n] = o[n - d]; n++ }
                    out.n = n
                }
            }
        }
    }
}

/** ZIP arşivinden tek tek dosya okur (yalnızca .xlsx için gereken kadarı: depolanmış ve DEFLATE). */
class ZipReader(private val data: ByteArray) {
    private fun u16(p: Int) = (data[p].toInt() and 0xFF) or ((data[p + 1].toInt() and 0xFF) shl 8)
    private fun u32(p: Int) = u16(p) or (u16(p + 2) shl 16)

    private class Entry(val name: String, val method: Int, val compSize: Int, val localOffset: Int)

    private val entries: Map<String, Entry> by lazy {
        // Merkezî dizinin sonu (EOCD) dosyanın sonundan geriye doğru aranır
        var eocd = -1
        var p = data.size - 22
        while (p >= maxOf(0, data.size - 65_557)) { if (u32(p) == 0x06054b50) { eocd = p; break }; p-- }
        if (eocd < 0) throw Inflate.Error("ZIP dizini bulunamadı")
        val count = u16(eocd + 10)
        var c = u32(eocd + 16)
        val out = mutableMapOf<String, Entry>()
        repeat(count) {
            if (c + 46 > data.size || u32(c) != 0x02014b50) throw Inflate.Error("Bozuk ZIP dizini")
            val method = u16(c + 10)
            val comp = u32(c + 20)
            val nameLen = u16(c + 28); val extraLen = u16(c + 30); val commentLen = u16(c + 32)
            val local = u32(c + 42)
            val name = data.copyOfRange(c + 46, c + 46 + nameLen).decodeToString()
            out[name] = Entry(name, method, comp, local)
            c += 46 + nameLen + extraLen + commentLen
        }
        out
    }

    val names: Set<String> get() = entries.keys

    fun read(name: String): ByteArray? {
        val e = entries[name] ?: entries.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: return null
        val p = e.localOffset
        if (p + 30 > data.size || u32(p) != 0x04034b50) throw Inflate.Error("Bozuk ZIP kaydı")
        val start = p + 30 + u16(p + 26) + u16(p + 28)
        return when (e.method) {
            0 -> data.copyOfRange(start, (start + e.compSize).coerceAtMost(data.size))
            8 -> Inflate.inflate(data, start)
            else -> throw Inflate.Error("Desteklenmeyen sıkıştırma (${e.method})")
        }
    }
}
