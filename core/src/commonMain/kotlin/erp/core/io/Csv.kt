package erp.core.io

import erp.core.budget.*
import erp.core.model.*
import erp.core.parse.StatementParseException
import erp.core.parse.StatementParser
import erp.core.text.TrText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Basit CSV okuma/yazma: ; , ve sekme ayırıcıları, tırnaklı alanlar. */
object Csv {
    /**
     * Satırlarda en tutarlı biçimde birden çok sütun çıkaran ayırıcı. Eşitlikte ; önce gelir (Türkçe Excel);
     * hiçbiri sütun çıkarmıyorsa (tek sütunlu dosya) virgül, metnin içindeki virgüller yüzünden seçilmez.
     */
    fun detectDelimiter(text: String): Char {
        val sample = text.lineSequence().filter { it.isNotBlank() }.take(10).toList()
        fun score(d: Char): Int {
            val widths = sample.map { split(it, d).size }
            val common = widths.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return 0
            // Sütun sayısı satırdan satıra değişen ayırıcı (metin içindeki virgül gibi) puan almaz:
            // satırların çoğu aynı sayıda sütun vermeli
            return if (common.key > 1 && common.value * 2 > widths.size) common.value * 100 + common.key else 0
        }
        return listOf(';', '\t', ',').maxBy(::score)
    }

    /** Tırnaklı alanlar birden çok satıra yayılabilir (notlardaki yeni satırlar). */
    fun parse(text: String, delimiter: Char = detectDelimiter(text)): List<List<String>> {
        val t = text.removePrefix("﻿")
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        fun endField() { row += sb.toString().trim(); sb.clear() }
        fun endRow() { endField(); if (row.any { it.isNotEmpty() }) rows += row; row = mutableListOf() }
        while (i < t.length) {
            val c = t[i]
            when {
                c == '"' && quoted && i + 1 < t.length && t[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> sb.append(c)
                c == delimiter -> endField()
                c == '\r' && i + 1 < t.length && t[i + 1] == '\n' -> { endRow(); i++ }
                c == '\n' || c == '\r' -> endRow()
                else -> sb.append(c)
            }
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    fun split(line: String, d: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == d && !quoted -> { out += sb.toString().trim(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString().trim()
        return out
    }

    private val NUMBER = Regex("""^[-+]?[\d.,]+$""")

    /**
     * Alanı tırnaklar. `=`, `+`, `-`, `@` (ya da sekme / satır başı) ile başlayan metin Excel'de formül olarak
     * çalıştırılabilir (CSV injection: işyeri adı ya da not "=HYPERLINK(...)" olabilir): başına `'` eklenir.
     * Sayılar (eksi tutarlar) olduğu gibi kalır.
     */
    fun escape(s: String, d: Char = ';'): String {
        val v = if (s.isNotEmpty() && s[0] in "=+-@\t\r" && !NUMBER.matches(s)) "'$s" else s
        return if (v.any { it == d || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
    }

    /** Excel'in Türkçe ayarlarıyla doğrudan açılan biçim: ; ayırıcı, UTF-8 BOM. */
    fun write(header: List<String>, rows: List<List<String>>): String =
        "﻿" + (listOf(header) + rows).joinToString("\r\n") { r -> r.joinToString(";") { escape(it) } } + "\r\n"
}

/** Dışa aktarma tabloları. Tutarlar Türkçe biçimde (1234,56), tarihler gg.aa.yyyy. */
object CsvExport {
    private fun LocalDate.tr() = "${day.toString().padStart(2, '0')}.${(month.ordinal + 1).toString().padStart(2, '0')}.$year"
    private fun Money.plain() = format(withSymbol = false).replace(".", "")

    data class TxRow(val card: String, val tx: StatementTransaction, val category: SpendCategory, val merchant: String, val note: TxNote?)

    fun transactions(rows: List<TxRow>) = Csv.write(
        if (erp.core.text.L10n.english) listOf("Date", "Card", "Merchant", "Description", "Category", "Type", "Amount (TL)", "Installment", "Foreign currency", "Note", "Tags")
        else listOf("Tarih", "Kart", "İşyeri", "Açıklama", "Kategori", "Tür", "Tutar (TL)", "Taksit", "Döviz", "Not", "Etiketler"),
        rows.map { r ->
            listOf(
                r.tx.date.tr(), r.card, r.merchant, r.tx.description, r.category.label, r.tx.type.label, r.tx.amount.plain(),
                r.tx.installment?.let { "${it.current}/${it.total}" } ?: "",
                r.tx.foreign?.let { "${it.amount} ${it.currency}" } ?: "",
                r.note?.note ?: "", r.note?.tags?.joinToString(", ") ?: "",
            )
        },
    )

    /** Abonelik listesi; sütun sırası [CsvSubscriptionImport] ile geri okunur (başlıklar açık dilde). */
    fun subscriptions(subs: List<Subscription>, today: LocalDate) = Csv.write(
        listOf(
            erp.core.text.tr("Ad", "Name"), erp.core.text.tr("Tutar", "Amount"), erp.core.text.tr("Para birimi", "Currency"),
            erp.core.text.tr("Döngü", "Cycle"), erp.core.text.tr("Sonraki yenileme", "Next renewal"), erp.core.text.tr("Kategori", "Category"),
            erp.core.text.tr("Ödeme yöntemi", "Payment method"), erp.core.text.tr("Durum", "Status"),
            erp.core.text.tr("Deneme bitişi", "Trial ends"), erp.core.text.tr("Not", "Note"),
            // Geri alırken gün kaymasın (31 → Şubat'ta 28): asıl başlangıç ve ekstre eşleşme metni de yazılır
            erp.core.text.tr("Başlangıç", "Anchor"), erp.core.text.tr("Ekstre metni", "Statement text"),
        ),
        subs.map { s ->
            listOf(
                s.name, s.amount.plain(), s.currency.symbol, s.cycle.label, s.nextRenewal(today).tr(), s.category.label,
                s.paymentMethod ?: "", if (s.active) erp.core.text.tr("Aktif", "Active") else erp.core.text.tr("Durduruldu", "Paused"),
                s.trialEnd?.tr() ?: "", s.note, s.renewalAnchor.tr(), s.matchText ?: "",
            )
        },
    )

    fun bills(bills: List<Bill>, data: UserData) = Csv.write(
        if (erp.core.text.L10n.english) listOf("Title", "Type", "Period", "Amount", "Due date", "Paid", "Paid by", "Split", "Usage", "Note")
        else listOf("Başlık", "Tür", "Dönem", "Tutar", "Son ödeme", "Ödendi", "Ödeyen", "Paylaşım", "Tüketim", "Not"),
        bills.sortedBy { it.dueDate }.map { b ->
            listOf(
                b.title, b.type.label, "${b.period.month.ordinal + 1}.${b.period.year}", b.amount.plain(), b.dueDate.tr(),
                b.paidDate?.tr() ?: "", b.paidBy?.let(data::personName) ?: "",
                b.participants.joinToString(", ") { data.personName(it.personId) },
                b.consumption?.let { "$it ${b.type.unit ?: ""}".trim() } ?: "", b.note,
            )
        },
    )
}

/**
 * [CsvExport.subscriptions] ile dışa aktarılmış abonelik listesini (Türkçe ya da İngilizce başlıklı) geri okur.
 * Sütunlar sırayla: ad, tutar, para birimi, döngü, sonraki yenileme, kategori, ödeme yöntemi, durum, deneme bitişi, not.
 */
object CsvSubscriptionImport {
    private val HEADERS = setOf("ad", "name")

    /** Metin bu uygulamanın abonelik dışa aktarımı mı (ilk satır başlığına bakarak). */
    fun looksLike(text: String): Boolean {
        val header = Csv.parse(text).firstOrNull()?.map { it.trim().lowercase() } ?: return false
        return header.size >= 5 && header[0] in HEADERS && (header[3] == "döngü" || header[3] == "cycle")
    }

    /** Okunan abonelikler ve atlanan satır sayısı. [newId] her kayıt için yeni kimlik üretir. */
    fun parse(text: String, newId: () -> String): Pair<List<Subscription>, Int> {
        val rows = Csv.parse(text).drop(1).filter { r -> r.any { it.isNotBlank() } }
        var skipped = 0
        val subs = rows.mapNotNull { r ->
            fun col(i: Int) = r.getOrNull(i)?.trim().orEmpty()
            val name = col(0)
            val amount = CsvImport.parseAmount(col(1))
            val next = CsvImport.parseDate(col(4))
            if (name.isEmpty() || amount == null || next == null) { skipped++; return@mapNotNull null }
            fun <E> match(entries: List<E>, value: String, tr: (E) -> String, en: (E) -> String) =
                entries.firstOrNull { e -> value.equals(tr(e), ignoreCase = true) || value.equals(en(e), ignoreCase = true) }
            Subscription(
                id = newId(), name = name, amount = amount.abs(),
                currency = Currency.entries.firstOrNull { it.symbol.equals(col(2), ignoreCase = true) || it.name.equals(col(2), ignoreCase = true) } ?: Currency.TRY,
                cycle = match(Cycle.entries, col(3), { it.trLabel }, { it.enLabel }) ?: Cycle.MONTHLY,
                renewalAnchor = CsvImport.parseDate(col(10)) ?: next,
                category = match(SubscriptionCategory.entries, col(5), { it.trLabel }, { it.enLabel }) ?: SubscriptionCategory.OTHER,
                paymentMethod = col(6).ifEmpty { null },
                active = col(7).lowercase() !in setOf("durduruldu", "paused"),
                trialEnd = CsvImport.parseDate(col(8)),
                note = col(9),
                matchText = col(11).ifEmpty { null },
            )
        }
        return subs to skipped
    }
}

/**
 * Desteklenmeyen bankaların ya da banka hesap hareketlerinin CSV/Excel dökümünü içe alır.
 * Sütunlar başlıktan tanınır (Tarih, Açıklama, Tutar…); başlık yoksa içerikten tahmin edilir.
 * Sonuç, uygulamanın kendi düz biçimine ([CsvStatementParser]) çevrilir; ham metin olarak bu saklanır,
 * böylece yedekleme ve yeniden okuma diğer ekstreler gibi çalışır.
 */
object CsvImport {
    /** [flipped]: dökümdeki işaretler çevrildi mi (harcamalar eksi yazılmıştı). */
    data class Preview(val normalized: String, val statement: CardStatement, val skipped: Int, val flipped: Boolean = false)

    private val DATE = Regex("""^\d{1,2}[./-]\d{1,2}[./-]\d{2,4}$|^\d{4}-\d{2}-\d{2}$""")
    private val AMOUNT = Regex("""^[-+]?\s*[\d.,]+\s*[-+]?(\s*(TL|TRY))?$""", RegexOption.IGNORE_CASE)

    /**
     * [dayFirst]: "03/11/2026" gün/ay mı (Türkiye) yoksa ay/gün mü (ABD)? Dökümün tamamına bakılarak
     * [dayFirstFor] ile belirlenir. Makul aralık (1990–2100) dışındaki yıllar okunmaz: bozuk bir satır
     * istatistiklerde binlerce boş ay açmasın.
     */
    fun parseDate(s: String, dayFirst: Boolean = true): LocalDate? = runCatching {
        // "1.2.2026 14:30" gibi saatli tarih: saat kısmı atılır (take(10) "1.2.2026 1" bırakıyordu)
        val t = s.trim().substringBefore(' ').substringBefore('T').take(10)
        val date = if (Regex("""^\d{4}-\d{2}-\d{2}$""").matches(t)) LocalDate.parse(t)
        else {
            val parts = t.split('.', '/', '-').map { it.trim() }
            val (a, b, y) = parts.map { it.toInt() }
            val (d, m) = if (dayFirst) a to b else b to a
            // Yalnızca iki haneli yıl kısaltmadır ("26" → 2026); "0001" gibi dört haneli bozuk yıl reddedilir
            LocalDate(if (parts[2].length <= 2) 2000 + y else y, m, d)
        }
        date.takeIf { it.year in 1990..2100 }
    }.getOrNull()

    /**
     * Tarih sütunu gün/ay mı ay/gün mü? Bir değerin ilk alanı 12'den büyükse gün/ay, ikinci alanı büyükse ay/gün.
     * Hiçbiri karar vermiyorsa Türk bankalarının biçimi (gün/ay) varsayılır.
     */
    fun dayFirstFor(values: List<String>): Boolean {
        var dayFirst = 0; var monthFirst = 0
        values.forEach { v ->
            val t = v.trim().substringBefore(' ').take(10)
            if (Regex("""^\d{4}-""").containsMatchIn(t)) return@forEach
            val parts = t.split('.', '/', '-').mapNotNull { it.trim().toIntOrNull() }
            if (parts.size != 3) return@forEach
            if (parts[0] > 12) dayFirst++
            if (parts[1] > 12) monthFirst++
        }
        return monthFirst == 0 || dayFirst > monthFirst
    }

    fun parseAmount(s: String): Money? {
        var t = s.trim().replace(Regex("""\s*(TL|TRY)$""", RegexOption.IGNORE_CASE), "").replace(" ", "")
        if (t.isEmpty() || !t.any(Char::isDigit)) return null
        var neg = false
        if (t.endsWith("-")) { neg = true; t = t.dropLast(1) }
        if (t.endsWith("+")) t = t.dropLast(1)
        if (t.startsWith("-")) { neg = !neg; t = t.drop(1) }
        if (t.startsWith("+")) t = t.drop(1)
        val lastComma = t.lastIndexOf(',')
        val lastDot = t.lastIndexOf('.')
        val m = runCatching {
            when {
                // Yalnız virgül ve her virgülden sonra tam 3 hane: İngilizce binlik ayırıcı (1,234 = bin iki yüz otuz dört)
                lastDot < 0 && lastComma >= 0 && t.split(',').let { p -> p.size >= 2 && p[0].isNotEmpty() && p[0].length <= 3 && p.drop(1).all { it.length == 3 } } ->
                    Money.parseTr(t.replace(",", ""))
                lastComma > lastDot -> Money.parseTr(t)                                // 1.234,56
                lastDot > lastComma && t.length - lastDot - 1 <= 2 -> Money.parseEn(t) // 1,234.56
                else -> Money.parseTr(t.replace(",", "").replace(".", ""))            // 1234
            }
        }.getOrNull() ?: return null
        return if (neg) -m else m
    }

    /**
     * Başlıkta adı geçen sütun: önce tam eşleşme, sonra içerme. [exclude]'daki sütunlar (başka role atanmış olanlar)
     * atlanır; yoksa "İşlem Tarihi" başlığı "İŞLEM" adayıyla açıklama sütunu sanılırdı.
     */
    private fun headerIndex(header: List<String>, vararg names: String, exclude: Set<Int> = emptySet()): Int {
        val folded = header.map { TrText.fold(it).trim() }
        val candidates = folded.indices.filter { it !in exclude }
        return candidates.firstOrNull { i -> names.any { folded[i] == it } }
            ?: candidates.firstOrNull { i -> names.any { folded[i].contains(it) } }
            ?: -1
    }

    /**
     * Son 4 hane girilmeyen döküm için kart adından türetilen kararlı kısa kod ("C" + 3 karakter). Hepsi "CSV"
     * olsaydı farklı hesapların dökümleri aynı kart anahtarını paylaşır, aynı gün bitenler birbirinin yerine geçerdi.
     */
    fun fallbackLast4(cardName: String): String {
        var h = 0x811C9DC5.toInt()
        TrText.fold(cardName).trim().ifEmpty { "CSV" }.forEach { c -> h = (h xor c.code) * 0x01000193 }
        return "C" + (h.toLong() and 0xFFFFFFFFL).toString(36).uppercase().padStart(3, '0').takeLast(3)
    }

    /** [flip] null ise işaretler sezgiyle çevrilir; kullanıcı önizlemede yönü kendisi seçebilir. */
    fun preview(text: String, cardName: String, last4: String, flip: Boolean? = null): Preview {
        val rows = Csv.parse(text)
        if (rows.isEmpty()) throw StatementParseException(erp.core.text.tr("Dosya boş.", "The file is empty."))
        val header = rows.first()
        val hasHeader = header.none { DATE.matches(it.trim()) }
        val body = if (hasHeader) rows.drop(1) else rows
        var dateCol = if (hasHeader) headerIndex(header, "TARIH", "DATE") else -1
        var amountCol = if (hasHeader) headerIndex(header, "TUTAR", "AMOUNT", "MIKTAR", exclude = setOf(dateCol)) else -1
        val debitCol = if (hasHeader) headerIndex(header, "BORC", "DEBIT", exclude = setOf(dateCol, amountCol)) else -1
        val creditCol = if (hasHeader) headerIndex(header, "ALACAK", "CREDIT", exclude = setOf(dateCol, amountCol, debitCol)) else -1
        var descCol = if (hasHeader) headerIndex(header, "ACIKLAMA", "ISLEM", "ISYERI", "DESCRIPTION", "MERCHANT",
            exclude = setOf(dateCol, amountCol, debitCol, creditCol) + header.indices.filter { i ->
                TrText.fold(header[i]).let { "TARIH" in it || "TUTAR" in it || "BAKIYE" in it || "BALANCE" in it || "DATE" in it }
            }) else -1
        val width = body.maxOfOrNull { it.size } ?: 0
        fun share(col: Int, p: (String) -> Boolean) = body.count { r -> r.getOrNull(col)?.let(p) == true }.toDouble() / body.size.coerceAtLeast(1)
        if (dateCol < 0) dateCol = (0 until width).firstOrNull { c -> share(c) { DATE.matches(it.trim()) } > 0.6 } ?: -1
        // Bakiye sütunu tutar sanılmasın: Türk bankalarında son sayısal sütun çoğu zaman bakiyedir
        val balanceCols = if (hasHeader) header.indices.filter { i -> TrText.fold(header[i]).let { "BAKIYE" in it || "BALANCE" in it } }.toSet() else emptySet()
        if (amountCol < 0 && debitCol < 0) amountCol = (0 until width).filter { it != dateCol && it !in balanceCols }
            .lastOrNull { c -> share(c) { AMOUNT.matches(it.trim()) && it.any(Char::isDigit) } > 0.6 } ?: -1
        if (descCol < 0) descCol = (0 until width).filter { it != dateCol && it != amountCol }
            .maxByOrNull { c -> body.sumOf { it.getOrNull(c)?.length ?: 0 } } ?: -1
        if (dateCol < 0) throw StatementParseException(erp.core.text.tr("Tarih sütunu bulunamadı.", "No date column found."))
        if (amountCol < 0 && debitCol < 0) throw StatementParseException(erp.core.text.tr("Tutar sütunu bulunamadı.", "No amount column found."))

        var skipped = 0
        val dayFirst = dayFirstFor(body.mapNotNull { it.getOrNull(dateCol) })
        val parsed = body.mapNotNull { r ->
            val date = r.getOrNull(dateCol)?.let { parseDate(it, dayFirst) }
            val amount = if (amountCol >= 0) r.getOrNull(amountCol)?.let(::parseAmount)
            else {
                val debit = r.getOrNull(debitCol)?.let(::parseAmount)?.abs()
                val credit = r.getOrNull(creditCol)?.let(::parseAmount)?.abs()
                when { debit != null && !debit.isZero -> debit; credit != null -> -credit; else -> null }
            }
            val desc = r.getOrNull(descCol)?.trim().orEmpty().ifEmpty { "İşlem" }
            if (date == null || amount == null || amount.isZero) { skipped++; null } else Triple(date, desc, amount)
        }
        if (parsed.isEmpty()) throw StatementParseException(erp.core.text.tr("Okunabilen satır yok.", "No readable rows."))
        // Hesap dökümlerinde harcamalar eksi yazılır; uygulamada harcama artı (borç artışı) sayılır.
        // Çevrilen dökümde para girişleri (maaş, gelen havale) iade değildir: harcamadan düşmesin diye
        // "ödeme" sayılır; açıklamasında iade geçenler iade kalır.
        val flip = flip ?: (amountCol >= 0 && parsed.count { it.third.isNegative } > parsed.size / 2)
        val lines = parsed.map { (d, desc, a) ->
            val amount = if (flip) -a else a
            // Borç/alacak sütunlu dökümde alacaklar da para girişidir (maaş, gelen havale): iade sayılıp harcamadan düşmesin
            val inflow = amount.isNegative && (flip || amountCol < 0)
            val type = if (inflow) (if ("IADE" in TrText.fold(desc)) TxType.REFUND else TxType.PAYMENT).name else ""
            listOfNotNull(d.toString(), desc.replace(";", ",").replace("\r", " ").replace("\n", " "), amount.minor.toString(), type.ifEmpty { null })
        }
        val normalized = buildString {
            appendLine(CsvStatementParser.MARKER)
            appendLine("kart;${cardName.replace(";", ",")};${last4.filter(Char::isLetterOrDigit).take(4).ifEmpty { fallbackLast4(cardName) }}")
            lines.forEach { appendLine(it.joinToString(";")) }
        }
        return Preview(normalized, CsvStatementParser.parse(normalized), skipped, flip)
    }
}

/** Uygulamanın CSV içe aktarımı için kullandığı düz biçimin okuyucusu. */
object CsvStatementParser : StatementParser {
    const val MARKER = "#KISISEL-ERP-CSV 1"
    override val bank = Bank.OTHER

    override fun canParse(text: String) = text.trimStart().startsWith(MARKER)

    /** Canlı hareket dosyasıysa ait olduğu kartın anahtarı (kart satırının 4. alanı); değilse null. */
    fun liveOf(text: String): String? {
        if (!canParse(text)) return null
        return text.trimStart().lineSequence().drop(1).firstOrNull()?.split(';')?.getOrNull(3)?.trim()?.ifBlank { null }
    }

    /** İlk satırdaki kart adı (yalnızca CSV içe aktarımlarında). */
    fun cardName(text: String): String? =
        text.lineSequence().drop(1).firstOrNull()?.split(';')?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /**
     * Ekran görüntüsünden eklenen hareketleri bu biçimde yazar. Kart satırının 4. alanı ait oldukları kartın
     * anahtarıdır; işlem satırlarında tür, taksit ("2/4/35094") ve banka kategorisi de tutulur.
     */
    fun writeLive(name: String, last4: String, cardKey: String, txs: List<StatementTransaction>): String = buildString {
        fun safe(s: String) = s.replace(";", ",").replace("\r", " ").replace("\n", " ")
        appendLine(MARKER)
        appendLine("kart;${safe(name)};$last4;$cardKey")
        txs.sortedBy { it.date }.forEach { t ->
            val inst = t.installment?.let { "${it.current}/${it.total}/${it.totalAmount.minor}" } ?: ""
            appendLine(listOf(t.date.toString(), safe(t.description), t.amount.minor.toString(), t.type.name, inst, safe(t.bankCategory ?: "")).joinToString(";"))
        }
    }

    override fun parse(text: String): CardStatement {
        val lines = text.trim().lines()
        val card = lines.getOrNull(1)?.split(';') ?: throw StatementParseException("Kart satırı yok")
        val txs = lines.drop(2).filter { it.isNotBlank() }.map { l ->
            val parts = l.split(';')
            if (parts.size < 3) throw StatementParseException("Bozuk satır: $l")
            val (d, desc, a) = parts
            val amount = Money(a.toLongOrNull() ?: throw StatementParseException("Bozuk tutar: $a"))
            val folded = TrText.fold(desc)
            val type = parts.getOrNull(3)?.let { n -> TxType.entries.firstOrNull { it.name == n } } ?: when {
                !amount.isNegative -> TxType.PURCHASE
                "ODEME" in folded || "TAHSILAT" in folded || "AKTARIM" in folded -> TxType.PAYMENT
                else -> TxType.REFUND
            }
            val inst = parts.getOrNull(4)?.split('/')?.takeIf { it.size == 3 }?.let { (c, t, m) ->
                runCatching { Installment(c.toInt(), t.toInt(), Money(m.toLong())) }.getOrNull()
            }
            StatementTransaction(runCatching { LocalDate.parse(d) }.getOrElse { throw StatementParseException("Bozuk tarih: $d") }, desc, amount, type, inst, bankCategory = parts.getOrNull(5)?.ifBlank { null })
        }
        if (txs.isEmpty()) throw StatementParseException("İşlem yok")
        val last = txs.maxOf { it.date }
        val total = txs.map { it.amount }.sum()
        return CardStatement(
            bank = Bank.OTHER, cardLast4 = card.getOrNull(2) ?: "CSV", statementDate = last, dueDate = last.plus(DatePeriod(days = 10)),
            totalDebt = total, minimumPayment = Money.ZERO, previousBalance = Money.ZERO, transactions = txs,
            liveOf = card.getOrNull(3)?.ifBlank { null },
        )
    }
}
