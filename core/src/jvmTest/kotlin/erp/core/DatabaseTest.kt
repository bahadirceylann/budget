package erp.core

import erp.core.budget.*
import erp.core.db.EncryptedDb
import erp.core.db.ErpRepository
import erp.core.model.Money
import erp.core.parse.StatementParsers
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.*

class DatabaseTest {
    private val d = LocalDate(2026, 11, 1)
    private val sample = UserData(
        people = listOf(Person("ali", "Ali"), Person("ayse", "Ayşe")),
        subscriptions = listOf(
            Subscription("s1", "Claude", Money(2000), Currency.USD, Cycle.MONTHLY, d, SubscriptionCategory.SOFTWARE,
                paymentMethod = "Kart •1234", priceHistory = listOf(PricePoint(d, Money(1800)), PricePoint(d, Money(2000)))),
            Subscription("s2", "Spotify", Money(9999), renewalAnchor = d, active = false),
        ),
        bills = listOf(
            Bill("b1", "Doğalgaz", BillType.GAS, Money(90000), d, d, d, ME, SplitMode.PERCENT,
                listOf(Participant(ME, 5000), Participant("ali", 3000), Participant("ayse", 2000)), consumption = 40.5),
            Bill("b2", "Su", BillType.WATER, Money(10000), d, d),
        ),
        settlements = listOf(Settlement("t1", "ali", ME, Money(5000), d, "elden")),
        fxRates = mapOf(Currency.USD to 43.4),
        dismissedSuggestions = setOf("Apple|1900"),
        incomes = listOf(Income("i1", "Maaş", Money(4_500_000), 15)),
        budgets = mapOf(SpendCategory.FOOD to Money(600_000)),
        categoryRules = mapOf("ESINTI CAFE" to SpendCategory.FOOD),
        merchantAliases = mapOf("ESINTI CAFE" to "Esinti"),
        txNotes = mapOf("k" to TxNote("iş yemeği", listOf("iş"))),
        cardPayments = listOf(CardPayment("p1", "GARANTI-8022", d, Money(100_00), d, accountId = "a1")),
        cardCycles = mapOf("GARANTI-8022" to CardCycle(15, 25)),
        goals = listOf(PurchaseGoal("g1", "Koltuk", Money(45_000_00), GoalCategory.FURNITURE, createdAt = d)),
        accounts = listOf(
            BankAccount("a1", "Maaş hesabı", "Garanti", AccountKind.CHECKING, Currency.TRY, Money(12_345_67), d, "not"),
            BankAccount("a2", "Altın", "İş", AccountKind.SAVINGS, Currency.XAU, Money(1_250), d),
        ),
        holdings = listOf(
            Holding("h1", "THYAO", HoldingKind.STOCK, 1.5, Money(450_00), Money(310_25), d, accountId = "a1", note = "uzun vade"),
            Holding("h2", "Fon", HoldingKind.FUND, 120.0, Money(1_000_00), Money(9_10), d),
        ),
        cash = listOf(
            CashEntry("c1", d, CashKind.IN, Money(2_000_00)),
            CashEntry("c2", d, CashKind.SPEND, Money(150_00), "simit", SpendCategory.FOOD),
        ),
        sales = listOf(
            SaleItem("x1", "Bisiklet", Money(8_000_00), Money(6_500_00), "Sahibinden", SaleStatus.SOLD, d, d, Money(7_000_00), "g1", "kask dahil"),
            SaleItem("x2", "Kitaplar", Money(500_00), addedAt = d),
        ),
        shopping = listOf(ShoppingItem("l1", "Süt", "2 lt", Money(80_00)), ShoppingItem("l2", "Ekmek", done = true)),
        shoppingHistory = mapOf("süt" to 4, "ekmek" to 9),
        netWorthHistory = listOf(NetWorthSnapshot("2026-10", Money(100_000_00), Money(20_000_00)), NetWorthSnapshot("2026-11", Money(110_000_00), Money(18_000_00))),
    )

    /** Yeni bir UserData alanı eklenip örneğe konmazsa bu test düşer; böylece veritabanına yazılmayan alan gözden kaçmaz. */
    @Test fun sampleCoversEveryField() {
        val filled = Json.parseToJsonElement(sample.encode()).jsonObject
        val empty = Json.parseToJsonElement(UserData().encode()).jsonObject
        val missing = empty.keys.filter { it != "version" && filled[it] == empty[it] }
        assertTrue(missing.isEmpty(), "Örnek veride boş kalan alanlar: $missing")
    }

    @Test fun userDataRoundTrip() {
        val repo = ErpRepository(EncryptedDb.inMemory())
        repo.saveUserData(sample)
        assertEquals(sample, repo.loadUserData())
        repo.saveUserData(sample.copy(bills = emptyList()))
        assertTrue(repo.loadUserData().bills.isEmpty())
    }

    /** Masaüstü yalnızca değişen bölümleri yazar: her bölüm tek başına değişince de kaydedilmeli. */
    @Test fun partialSavesPersistEachSection() {
        val repo = ErpRepository(EncryptedDb.inMemory())
        repo.saveUserData(UserData())
        var previous = UserData()
        var current = UserData()
        listOf<(UserData) -> UserData>(
            { it.copy(accounts = sample.accounts) }, { it.copy(holdings = sample.holdings) }, { it.copy(cash = sample.cash) },
            { it.copy(sales = sample.sales) }, { it.copy(shopping = sample.shopping) }, { it.copy(shoppingHistory = sample.shoppingHistory) },
            { it.copy(netWorthHistory = sample.netWorthHistory) }, { it.copy(cardPayments = sample.cardPayments) },
        ).forEach { step ->
            current = step(current)
            repo.saveUserData(current, previous)
            previous = current
            assertEquals(current, repo.loadUserData())
        }
    }

    @Test fun statementRoundTripAndReparse() {
        val text = ParserSnippetTest::class.java.getDeclaredField("isbank").let { f ->
            f.isAccessible = true; f.get(ParserSnippetTest()) as String
        }
        val st = StatementParsers.parse(text)
        val repo = ErpRepository(EncryptedDb.inMemory())
        repo.saveStatement(st, text, "2026-12-03")
        repo.saveStatement(st, text, "2026-12-03") // aynı ekstre ikinci kez: çoğalmamalı
        assertEquals(1L, repo.statementCount())
        assertEquals(st, repo.loadStatements().single())
    }

    @Test fun statementDeleteReparseAndLabels() {
        val text = ParserSnippetTest::class.java.getDeclaredField("garanti").let { f ->
            f.isAccessible = true; f.get(ParserSnippetTest()) as String
        }
        val st = StatementParsers.parse(text)
        val repo = ErpRepository(EncryptedDb.inMemory())
        repo.saveStatement(st, text, "2026-12-03T10:00")
        val id = repo.statementId(st)
        assertEquals(text, repo.rawText(id))
        assertEquals(ErpRepository.StatementInfo("2026-12-03T10:00", StatementParsers.VERSION), repo.statementInfo()[id])
        assertEquals(st, repo.reparse(id, "2026-12-04T10:00"))
        assertEquals("2026-12-04T10:00", repo.statementInfo()[id]?.importedAt)
        repo.deleteStatement(id)
        assertEquals(0L, repo.statementCount())
        assertTrue(repo.loadStatements().isEmpty())

        repo.setMeta("card_label:GARANTI-0000", "Ortak kart")
        repo.setMeta("theme", "DARK")
        assertEquals(mapOf("card_label:GARANTI-0000" to "Ortak kart"), repo.metaWithPrefix("card_label:"))
        repo.deleteMeta("card_label:GARANTI-0000")
        assertTrue(repo.metaWithPrefix("card_label:").isEmpty())
    }

    @Test fun encryptedFileNeedsTheRightKey() {
        val dir = Files.createTempDirectory("erp-db").toFile()
        val file = File(dir, "test.db")
        val key = Random.nextBytes(EncryptedDb.KEY_BYTES)
        EncryptedDb.open(file, key).use { ErpRepository(it).saveUserData(sample) }

        // Dosyada düz metin bulunmamalı
        val bytes = file.readBytes()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("SQLite format 3"), "Dosya şifresiz görünüyor")
        assertFalse(String(bytes, Charsets.UTF_8).contains("Doğalgaz"), "Düz metin veri dosyada okunabiliyor")

        EncryptedDb.open(file, key).use { assertEquals(sample, ErpRepository(it).loadUserData()) }
        assertFails { EncryptedDb.open(file, Random.nextBytes(EncryptedDb.KEY_BYTES)).use { ErpRepository(it).loadUserData() } }
        dir.deleteRecursively()
    }
}
