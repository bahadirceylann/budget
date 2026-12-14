package erp.core.ai

import erp.core.budget.SpendCategory
import erp.core.model.Bank
import erp.core.model.CardStatement
import erp.core.model.Installment
import erp.core.model.InterestRates
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.model.sum
import erp.core.parse.Classifier
import erp.core.text.tr
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonObject

/**
 * Banka belgelerini (ekran görüntüsü, PDF ekstre, Excel/CSV dökümü, fiş fotoğrafı) yapay zekâyla okur.
 * Görüntü ve PDF olduğu gibi gönderilir (OCR ya da maskeleme yok); tablo dosyaları metne çevrilip gönderilir.
 * Model yalnızca okur; tutar hesapları, işaret düzeltmesi ve ekstre toplamının kontrolü burada, cihazda yapılır.
 *
 * İstem ve şema `scripts/ai_okuma_testi.py` ile gerçek belgelerde ölçülen hâlinden gelir; iki bilinen tuzak:
 *  - "örtüşen görüntüleri birleştir" talimatı yalnızca birden çok görüntüde eklenir: tek görüntüde model,
 *    gerçekten tekrar eden iki aynı işlemi (aynı gün iki 168 TL'lik Uber) tek sayıyordu;
 *  - İş Bankası borcu eksi gösterdiği için önceki bakiyenin işareti ters okunabiliyor: [reconcile] düzeltir.
 */
object DocumentAi {
    enum class DocType(val code: String) {
        CARD_STATEMENT("card_statement"), CARD_RECENT("card_recent_activity"), ACCOUNT("account_activity"),
        MIXED("mixed_activity"), RECEIPT("receipt"), BALANCE("balance_summary"), OTHER("other");

        companion object { fun of(code: String?) = entries.firstOrNull { it.code == code } ?: OTHER }
    }

    /** Gönderilecek belge. */
    sealed interface Input {
        /** Aynı ekranın sırayla alınmış görüntüleri (örtüşebilir) ya da tek görüntü. */
        class Images(val images: List<OpenRouter.Part.Image>) : Input
        class Pdf(val bytes: ByteArray) : Input
        /** Excel / CSV'nin metin hâli. */
        class Table(val text: String, val fileName: String) : Input
    }

    private val CATEGORY_HINTS = mapOf(
        SpendCategory.MARKET to "market, süpermarket, manav, fırın", SpendCategory.FOOD to "restoran, kafe, yemek siparişi",
        SpendCategory.TRANSPORT to "taksi, toplu taşıma, otopark, köprü-otoyol", SpendCategory.FUEL to "akaryakıt",
        SpendCategory.SHOPPING to "genel alışveriş, e-ticaret", SpendCategory.CLOTHING to "giyim, ayakkabı",
        SpendCategory.HEALTH to "eczane, hastane, doktor", SpendCategory.BILLS to "elektrik, su, doğalgaz, internet, aidat faturası",
        SpendCategory.DIGITAL to "dijital abonelik, uygulama, oyun, telefon hattı", SpendCategory.ENTERTAINMENT to "sinema, konser, etkinlik",
        SpendCategory.TRAVEL to "uçak, otel, otobüs bileti, tatil", SpendCategory.EDUCATION to "kitap, kırtasiye, kurs, okul",
        SpendCategory.HOME to "mobilya, ev eşyası, elektronik", SpendCategory.DONATION to "bağış",
        SpendCategory.FINANCE to "faiz, vergi, kart ücreti", SpendCategory.OTHER to "diğer ya da harcama değil",
    )

    fun prompt(input: Input, today: LocalDate): String {
        val multi = input is Input.Images && input.images.size > 1
        val what = when (input) {
            is Input.Images -> if (multi) "Ekte bir banka uygulamasından sırayla alınmış ${input.images.size} ekran görüntüsü ya da fiş/fatura fotoğrafları var."
                else "Ekte bir banka uygulamasının ekran görüntüsü ya da bir fiş/fatura fotoğrafı var."
            is Input.Pdf -> "Ekte bir Türk bankasına ait PDF belge var (kredi kartı ekstresi, dönem içi işlemler ya da hesap dökümü)."
            is Input.Table -> "Aşağıda bir bankadan indirilmiş işlem dökümü var (\"${input.fileName}\", Excel/CSV'den metne çevrildi; sütunlar ; ile ayrık)."
        }
        val overlap = if (!multi) "" else """
            |Görüntüler aynı ekranın kaydırılmış parçalarıdır ve ÖRTÜŞEBİLİR: bir görüntünün sonundaki satırlar sonraki
            |görüntünün başında tekrar görünüyorsa onları YALNIZCA BİR KEZ yaz.
            |""".trimMargin()
        return """
            |$what
            |$overlap
            |Aynı tarih, açıklama ve tutarla art arda gelen satırlar AYRI işlemlerdir (ör. aynı gün iki taksi); hepsini yaz.
            |
            |Görev: belgede görünen HER işlemi eksiksiz çıkar. Uydurma; görünmeyen işlem ekleme. Kurallar:
            |- Telefon durum çubuğu (saat, pil), menüler, sekmeler, başlıklar, toplam satırları, faiz oranı tabloları, yasal metin işlem değildir.
            |- "Önceki ekstre bakiyesi / devir / önceki dönem borcu" işlem değildir; ekstredeyse previous_balance'a yaz.
            |- İşaret: bankanın gösterimi ne olursa olsun KART BORCUNU ARTIRAN pozitif, azaltan (kart ödemesi, iade) negatif.
            |  Banka hesabındaki (vadesiz) işlemlerde para çıkışı pozitif, girişi negatif. total_debt ve previous_balance borçsa pozitif.
            |- type: purchase (alışveriş, POS, fatura ödemesi), payment (kredi kartı borç ödemesi), refund (iade),
            |  fee (kart aidatı, hesap ücreti), interest (faiz), tax (KKDF/BSMV), cash_advance (nakit avans),
            |  transfer (havale, EFT, FAST, hesaplar arası aktarım, maaş ve gelen para), other.
            |- account: kredi kartı işlemi credit_card, vadesiz hesap işlemi bank_account. "Kredi kartı -", "Vadesiz TL -" gibi
            |  etiketler bunu anlamana yardım eder ama açıklamanın parçası değildir. "(İade)" ise type=refund.
            |- Tarih YYYY-MM-DD. Türk bankalarında gün önce gelir (12.11 = 12 Kasım). Yıl yazmıyorsa bugünden önceki en yakın
            |  tarihi kullan. "Ara" = Aralık, "Kas" = Kasım vb. Bugün: $today.
            |- Taksitli işlemde "(3/4)" gibi bilgiyi installment'a yaz; amount o satırda yazan tutardır.
            |- description: belgede yazdığı gibi (Türkçe harfleri kaybolmuşsa emin olduğun yerde düzelt).
            |  merchant: işyerinin sade, okunur adı (ör. "MIGROS SANAL MARKET ISTANBUL TR" → "Migros Sanal Market"); işyeri yoksa işlemin kısa adı.
            |- category (yalnızca harcama ve iadelerde; diğerlerinde OTHER): ${CATEGORY_HINTS.entries.joinToString("; ") { "${it.key.name} = ${it.value}" }}.
            |- Fiş ya da fatura fotoğrafıysa document_type=receipt: tek işlem yaz, tarih, işyeri ve ödenen TOPLAM tutar (pozitif), type=purchase, account=unknown.
            |- Ekstre değilse ekstreye ait alanlar (statement_date, due_date, total_debt, minimum_payment, previous_balance, limitler) null.
            |Tutarlar nokta ondalıklı dize ("1234.56"). Yalnızca şemaya uyan JSON döndür.
            """.trimMargin()
    }

    val schema: JsonObject by lazy {
        val money = { d: String -> Schema.str("$d; nokta ondalık, yoksa null", nullable = true) }
        Schema.obj(
            "document_type" to Schema.str(enum = DocType.entries.map { it.code }),
            "bank" to Schema.str("Bankanın adı", nullable = true),
            "card_last4" to Schema.str("Kart numarasının son 4 hanesi", nullable = true),
            "statement_date" to Schema.str("Hesap kesim tarihi YYYY-MM-DD", nullable = true),
            "due_date" to Schema.str("Son ödeme tarihi YYYY-MM-DD", nullable = true),
            "total_debt" to money("Ekstre (dönem) borcu"),
            "minimum_payment" to money("Asgari ödeme tutarı"),
            "previous_balance" to money("Önceki dönem borcu / devir"),
            "credit_limit" to money("Kart limiti"),
            "available_limit" to money("Kullanılabilir limit"),
            "monthly_interest_rate" to Schema.str("Alışveriş için aylık akdi faiz oranı yüzde (ör. \"3.75\")", nullable = true),
            "transactions" to Schema.arr(Schema.obj(
                "date" to Schema.str("YYYY-MM-DD"),
                "description" to Schema.str("Belgede yazdığı gibi"),
                "merchant" to Schema.str("İşyerinin sade adı"),
                "amount" to Schema.str("Kart borcunu artıran / hesaptan çıkan pozitif; nokta ondalık"),
                "type" to Schema.str(enum = listOf("purchase", "payment", "refund", "fee", "interest", "tax", "cash_advance", "transfer", "other")),
                "account" to Schema.str(enum = listOf("credit_card", "bank_account", "unknown")),
                "installment" to Schema.str("ör. 3/4", nullable = true),
                "pending" to Schema.bool("Bekleyen / provizyon"),
                "category" to Schema.str(enum = SpendCategory.entries.map { it.name }),
            )),
        )
    }

    fun request(input: Input, today: LocalDate): String {
        val text = prompt(input, today)
        val parts: List<OpenRouter.Part> = when (input) {
            is Input.Images -> listOf(OpenRouter.Part.Text(text)) + input.images
            is Input.Pdf -> listOf(OpenRouter.Part.Text(text), OpenRouter.Part.Pdf(input.bytes))
            is Input.Table -> listOf(OpenRouter.Part.Text(text + "\n\nDÖKÜM:\n" + input.text.take(MAX_TABLE_CHARS)))
        }
        return OpenRouter.request(listOf(OpenRouter.message("user", parts)), schema = "bank_document" to schema, maxTokens = 32_000)
    }

    /** Tablo metni bundan uzunsa kırpılır (ekstre dökümleri çok daha kısadır). */
    const val MAX_TABLE_CHARS = 150_000

    suspend fun read(transport: AiTransport, input: Input, today: LocalDate): Reading {
        val reply = OpenRouter.parseReply(transport.post(request(input, today)))
        return interpret(OpenRouter.parseJsonContent(reply), today, reply.costUsd)
    }

    // ───────────────────────── Yanıtın yorumlanması

    /** Modelin okuduğu tek işlem ve yapay zekânın verdiği işyeri adı ile kategori. */
    data class Tx(val tx: StatementTransaction, val merchant: String?, val category: SpendCategory?, val account: String, val pending: Boolean)

    /** Ekstre toplamı kontrolü: [expected] ekstrenin yazdığı borç, [computed] önceki bakiye + satırlar. */
    data class Check(val expected: Money, val computed: Money, val fixedPreviousSign: Boolean) {
        val ok get() = kotlin.math.abs(expected.minor - computed.minor) <= TOLERANCE
        val difference get() = expected - computed
    }

    /**
     * Okumanın sonucu, gideceği yere göre ayrılmış: kart ekstresi (toplam kontrolüyle), kartın henüz ekstreye
     * girmemiş hareketleri, banka hesabı hareketleri ve fişler. [merchants]: açıklama → yapay zekânın sade işyeri adı.
     */
    data class Reading(
        val type: DocType,
        val bank: Bank?,
        val bankName: String?,
        val cardLast4: String?,
        val statement: CardStatement?,
        val check: Check?,
        val cardActivity: List<StatementTransaction>,
        val accountActivity: List<StatementTransaction>,
        val receipts: List<Tx>,
        val merchants: Map<String, String>,
        val costUsd: Double?,
        /** Ekstre olduğu hâlde eksik kalan alanlar (kart numarası, son ödeme tarihi…): önizlemede gösterilir. */
        val warnings: List<String> = emptyList(),
    ) {
        val isEmpty get() = statement == null && cardActivity.isEmpty() && accountActivity.isEmpty() && receipts.isEmpty()
    }

    fun interpret(o: JsonObject, today: LocalDate, costUsd: Double? = null): Reading {
        val type = DocType.of(o.str("document_type"))
        val bankName = o.str("bank")
        val bank = Bank.fromName(bankName)
        val last4 = o.str("card_last4")?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
        val txs = o.arr("transactions").mapNotNull { tx(it, today) }
        val merchants = txs.mapNotNull { t -> t.merchant?.let { m -> t.tx.description to m } }.toMap()
        val warnings = mutableListOf<String>()

        if (type == DocType.RECEIPT) {
            return Reading(type, bank, bankName, last4, null, null, emptyList(), emptyList(), txs, merchants, costUsd)
        }
        val card = txs.filter { it.account != "bank_account" }
        val account = txs.filter { it.account == "bank_account" }.map { it.copy(tx = accountType(it)) }

        val total = money(o.str("total_debt"))
        val statementDate = date(o.str("statement_date"))
        if (type == DocType.CARD_STATEMENT && total != null && statementDate != null) {
            val prev = money(o.str("previous_balance")) ?: Money.ZERO
            val lines = card.map { it.tx }
            val (prevFixed, check) = reconcile(prev, lines.map { it.amount }.sum(), total.abs())
            val due = date(o.str("due_date")) ?: statementDate.plus(DatePeriod(days = 10)).also {
                warnings += tr("Son ödeme tarihi okunamadı; kesimden 10 gün sonrası varsayıldı.", "Due date not found; assumed 10 days after the cut-off.")
            }
            if (last4 == null) warnings += tr("Kart numarası okunamadı.", "Card number not found.")
            if (bank == null) warnings += tr("Banka tanınamadı.", "Bank not recognised.")
            val rate = o.str("monthly_interest_rate")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in 0.1..20.0 }
            val st = CardStatement(
                bank = bank ?: Bank.OTHER, cardLast4 = last4 ?: "0000",
                statementDate = statementDate, dueDate = due,
                totalDebt = total.abs(), minimumPayment = money(o.str("minimum_payment"))?.abs() ?: Money.ZERO,
                previousBalance = prevFixed,
                creditLimit = money(o.str("credit_limit"))?.abs(), availableLimit = money(o.str("available_limit")),
                rates = rate?.let { InterestRates(it, it, it, it) },
                transactions = lines,
            )
            return Reading(type, bank, bankName, last4, st, check, emptyList(), account.map { it.tx }, emptyList(), merchants, costUsd, warnings)
        }
        return Reading(
            if (type == DocType.CARD_STATEMENT) DocType.CARD_RECENT else type, bank, bankName, last4, null, null,
            card.map { it.tx }, account.map { it.tx }, emptyList(), merchants, costUsd,
        )
    }

    /**
     * Toplam kontrolü. Önceki bakiyenin işareti ters okunmuşsa (İş Bankası borcu eksiyle gösterir) çevrilmiş hâli
     * tutuyorsa o kullanılır. Döner: kullanılacak önceki bakiye ve kontrol sonucu.
     */
    fun reconcile(previous: Money, lines: Money, total: Money): Pair<Money, Check> {
        val asRead = Check(total, previous + lines, false)
        if (asRead.ok || previous.isZero) return previous to asRead
        val flipped = Check(total, -previous + lines, true)
        return if (flipped.ok) -previous to flipped else previous to asRead
    }

    private const val TOLERANCE = 5L // 5 kuruş: yuvarlama farkları

    private fun tx(o: JsonObject, today: LocalDate): Tx? {
        val date = date(o.str("date")) ?: return null
        if (date > today.plus(DatePeriod(days = 400))) return null
        val amount = money(o.str("amount"))?.takeIf { !it.isZero } ?: return null
        val description = o.str("description") ?: o.str("merchant") ?: return null
        val type = when (o.str("type")) {
            "purchase" -> if (amount.isNegative) TxType.REFUND else TxType.PURCHASE
            "payment", "transfer" -> TxType.PAYMENT
            "refund" -> TxType.REFUND
            "fee" -> TxType.FEE
            "interest" -> TxType.INTEREST
            "tax" -> TxType.TAX
            "cash_advance" -> TxType.CASH_ADVANCE
            else -> Classifier.classify(description, amount)
        }
        // Ödeme ve iade kart borcunu azaltır: model işareti unutsa da eksi; harcamalar artı
        val signed = when (type) {
            TxType.PAYMENT, TxType.REFUND -> if (o.str("account") == "bank_account") amount else -amount.abs()
            else -> amount
        }
        val installment = o.str("installment")?.let { Regex("""(\d+)\s*/\s*(\d+)""").find(it) }?.let { m ->
            val (c, t) = m.destructured
            val cur = c.toInt(); val tot = t.toInt()
            if (tot in 2..60 && cur in 1..tot) Installment(cur, tot, signed.abs() * tot) else null
        }
        val category = o.str("category")?.let { n -> SpendCategory.entries.firstOrNull { it.name == n } }
        return Tx(
            StatementTransaction(date, description, signed, type, installment, bankCategory = category?.takeIf { it != SpendCategory.OTHER }?.name),
            o.str("merchant")?.takeIf { it != description }, category, o.str("account") ?: "unknown", o.bool("pending"),
        )
    }

    /**
     * Banka hesabı satırının türü: hesaptan çıkan para (artı) harcamadır, ancak kart ödemesi ve aktarım
     * değildir (kart harcamaları zaten kartta sayılır). Giren para (eksi) iade değilse ödeme sayılır:
     * harcamadan düşmesin.
     */
    private fun accountType(t: Tx): StatementTransaction {
        val x = t.tx
        val type = when {
            x.type == TxType.PAYMENT -> TxType.PAYMENT
            x.amount.isNegative && x.type != TxType.REFUND -> TxType.PAYMENT
            else -> x.type
        }
        return x.copy(type = type)
    }

    /** "1234.56", "-12.5", "1,234.56", "1.234,56" */
    fun money(s: String?): Money? {
        val t = s?.trim()?.replace(" ", "")?.removeSuffix("TL")?.removeSuffix("₺") ?: return null
        if (t.isEmpty() || t.none(Char::isDigit)) return null
        return runCatching { erp.core.text.TrText.parseLooseAmount(t) }.getOrNull()
    }

    fun date(s: String?): LocalDate? = s?.trim()?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
