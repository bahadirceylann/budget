package erp.core.budget

import erp.core.text.tr
import erp.core.analysis.MerchantNormalizer
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.text.TrText
import kotlinx.serialization.Serializable

/** Harcama kategorileri. Bankaların verdiği başlıklardan bağımsız, uygulamanın kendi listesi. */
@Serializable
enum class SpendCategory(private val trLabel: String, private val enLabel: String) {
    MARKET("Market", "Groceries"),
    FOOD("Yeme-içme", "Food & drink"),
    TRANSPORT("Ulaşım", "Transport"),
    FUEL("Akaryakıt", "Fuel"),
    SHOPPING("Alışveriş", "Shopping"),
    CLOTHING("Giyim", "Clothing"),
    HEALTH("Sağlık", "Health"),
    BILLS("Faturalar", "Bills"),
    DIGITAL("Dijital & abonelik", "Digital & subscriptions"),
    ENTERTAINMENT("Eğlence", "Entertainment"),
    TRAVEL("Seyahat", "Travel"),
    EDUCATION("Eğitim", "Education"),
    HOME("Ev", "Home"),
    DONATION("Bağış", "Donations"),
    FINANCE("Faiz & ücret", "Interest & fees"),
    OTHER("Diğer", "Other");

    val label get() = tr(trLabel, enLabel)
}

/**
 * İşlemleri kategoriye ayırır. Öncelik sırası:
 * 1. kullanıcının bu işyeri için seçtiği kategori (öğrenilen kural),
 * 2. işyeri adındaki anahtar kelimeler,
 * 3. bankanın verdiği başlık (Garanti),
 * 4. Diğer.
 */
object Categorizer {
    private val keywords: List<Pair<SpendCategory, List<String>>> = listOf(
        SpendCategory.BILLS to listOf("FAT.ODE", "FATURA", "DOGALGA", "ANKARA SU", "ASKI", "ISKI", "ENERJISA", "BEDAS", "AYEDAS", "ELEKTRIK", "SUPERONLINE", "TURKNET", "TTNET", "AIDAT"),
        SpendCategory.DIGITAL to listOf("APPLE.COM", "GOOGLE", "YOUTUBE", "NETFLIX", "SPOTIFY", "DISNEY", "BLUTV", "EXXEN", "AMAZON PRIME", "CLAUDE", "ANTHROPIC", "OPENAI", "CHATGPT", "ICLOUD", "MICROSOFT", "ADOBE", "TURKCELL", "VODAFONE", "TURK TELEKOM", "COGNIUS", "STEAM", "PLAYSTATION", "XBOX", "EPIC GAMES"),
        SpendCategory.ENTERTAINMENT to listOf("BUBILET", "BILETIX", "PASSO", "SINEMA", "CINEMA", "KONSER", "MUZE", "TIYATRO", "BOWLING"),
        SpendCategory.FOOD to listOf("CAFE", "KAFE", "KAHVE", "COFFEE", "STARBUCKS", "SBX", "RESTORAN", "RESTAURANT", "LOKANTA", "BURGER", "PIZZA", "DONER", "KEBAP", "KOKOREC", "YEMEK", "UBER EATS", "YEMEKSEPETI", "TRENDYOL GO", "BUFE", "PUB", " BAR ", "BISTRO", "PASTANE", "ODTUCARD", "SIMIT", "TAKAGU"),
        SpendCategory.MARKET to listOf("MARKET", "MIGROS", "CARREFOUR", "A101", "BIM ", "SOK MARKET", "METRO ", "MACROCENTER", "GETIR", "BANABI", "GIDA", "FIRIN", "UNLU MAMUL", "MANAV", "KASAP", "OTOMAT"),
        SpendCategory.FUEL to listOf("SHELL", "OPET", "PETROL OFISI", "BP ", "AKARYAKIT", "AYTEMIZ", "LUKOIL"),
        SpendCategory.TRAVEL to listOf("OBILET", "THY", "TURK HAVA", "PEGASUS", "AJET", "SUNEXPRESS", "OTEL", "HOTEL", "BOOKING", "AIRBNB", "TURIZM", "ENUYGUN"),
        SpendCategory.TRANSPORT to listOf("EGO KART", "ISTANBULKART", "UBER", "BITAKSI", "TAKSI", "TAKSIDE", "SCOOTER", "MARTI", "OTOPARK", "TCDD", "BILET", "HGS", "OGS", "OTOYOL", "KOPRU"),
        SpendCategory.CLOTHING to listOf("SUPERSTEP", "LCW", "LC WAIKIKI", "DEFACTO", "KOTON", "ZARA", "H&M", "MAVI", "BERSHKA", "PULL&BEAR", "NIKE", "ADIDAS", "BOYNER", "FLO ", "TEKSTIL", "GIYIM"),
        SpendCategory.HEALTH to listOf("ECZANE", "ECZANESI", "HASTANE", "KLINIK", "SAGLIK", "DIS ", "OPTIK", "LABORATUVAR"),
        SpendCategory.EDUCATION to listOf("KITAP", "KIRTASIYE", "UNIVERSITE", "UDEMY", "COURSERA", "DR KITAP", "D&R"),
        SpendCategory.HOME to listOf("IKEA", "KOCTAS", "BAUHAUS", "MOBILYA", "ENGLISH HOME", "MADAME COCO", "POLIURE", "TEKNOSA", "MEDIAMARKT", "VATAN"),
        SpendCategory.DONATION to listOf("UNICEF", "BAGIS", "VAKFI", "DERNEGI", "KIZILAY", "LOSEV", "TEMA"),
        SpendCategory.SHOPPING to listOf("AMAZON", "TRENDYOL", "HEPSIBURADA", "HEPSIPAY", "N11", "DOLAP", "CICEKSEPETI", "MUCEVHER", "KUYUMCU"),
    ).map { (c, list) -> c to list.map(TrText::fold) }

    private val bankCategories: Map<String, SpendCategory> = mapOf(
        "SUPERMARKET" to SpendCategory.MARKET, "MARKET" to SpendCategory.MARKET, "GIDA" to SpendCategory.MARKET,
        "CAFE & RESTAURANT" to SpendCategory.FOOD, "RESTORAN" to SpendCategory.FOOD, "YEME ICME" to SpendCategory.FOOD,
        "ULASIM" to SpendCategory.TRANSPORT, "RENTACAR" to SpendCategory.TRANSPORT,
        "AKARYAKIT" to SpendCategory.FUEL, "GIYIM" to SpendCategory.CLOTHING, "TEKSTIL" to SpendCategory.CLOTHING,
        "SAGLIK" to SpendCategory.HEALTH, "ELEKTRONIK" to SpendCategory.HOME, "EGITIM" to SpendCategory.EDUCATION,
        "SEYAHAT" to SpendCategory.TRAVEL, "TURIZM" to SpendCategory.TRAVEL, "EGLENCE" to SpendCategory.ENTERTAINMENT,
    )

    /**
     * Başka kelimelerin içinde de geçen kısa anahtarlar yalnızca ayrı kelime olarak eşleşir:
     * "HEALTHY" içindeki THY, "PUBG" içindeki PUB, "TAKSIT" içindeki TAKSI, "SISTEMATIK" içindeki TEMA.
     */
    private val WHOLE_WORD = setOf("THY", "PUB", "TAKSI", "TEMA", "MARTI", "MAVI", "HGS", "OGS", "PASSO")

    private fun matches(folded: String, keyword: String): Boolean {
        if (keyword !in WHOLE_WORD) return keyword in folded
        var i = folded.indexOf(keyword)
        while (i >= 0) {
            val before = folded.getOrNull(i - 1)
            val after = folded.getOrNull(i + keyword.length)
            if ((before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())) return true
            i = folded.indexOf(keyword, i + 1)
        }
        return false
    }

    /** İşyerinin kalıcı anahtarı: kurallar ve notlar bu anahtarla saklanır. */
    fun merchantKey(description: String) = TrText.fold(MerchantNormalizer.normalize(description))

    fun categorize(t: StatementTransaction, rules: Map<String, SpendCategory> = emptyMap()): SpendCategory {
        when (t.type) {
            TxType.INTEREST, TxType.TAX, TxType.FEE -> return SpendCategory.FINANCE
            else -> {}
        }
        rules[merchantKey(t.description)]?.let { return it }
        return guess(t.description, t.bankCategory)
    }

    /** Kural olmadan tahmin. */
    fun guess(description: String, bankCategory: String? = null): SpendCategory {
        // Kısayoldan elle eklenen harcamada kullanıcının seçtiği kategori ("FOOD") doğrudan geçerlidir
        bankCategory?.let { bc -> SpendCategory.entries.firstOrNull { it.name == bc }?.let { return it } }
        val folded = TrText.fold(description)
        keywords.firstOrNull { (_, words) -> words.any { matches(folded, it) } }?.let { return it.first }
        bankCategory?.let { bc -> bankCategories[TrText.fold(bc)]?.let { return it } }
        return SpendCategory.OTHER
    }
}
