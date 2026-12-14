package erp.core

import erp.core.backup.BackupCrypto
import erp.core.budget.*
import erp.core.db.EncryptedDb
import erp.core.db.ErpRepository
import erp.core.model.Money
import erp.core.parse.StatementParsers
import kotlinx.datetime.LocalDate
import kotlin.test.*

class BackupTest {
    private fun snippet(name: String) = ParserSnippetTest::class.java.getDeclaredField(name).let { f ->
        f.isAccessible = true; f.get(ParserSnippetTest()) as String
    }

    private fun filledRepo(): ErpRepository {
        val repo = ErpRepository(EncryptedDb.inMemory())
        listOf("garanti", "isbank").forEach { n -> val t = snippet(n); repo.saveStatement(StatementParsers.parse(t), t, "2026-12-01T10:00") }
        repo.saveUserData(UserData(
            subscriptions = listOf(Subscription("s1", "Netflix", Money(22999), renewalAnchor = LocalDate(2026, 11, 5))),
            people = listOf(Person("ali", "Ali")),
            accounts = listOf(BankAccount("a1", "Maaş", balance = Money(5_000_00), updatedAt = LocalDate(2026, 12, 1))),
            holdings = listOf(Holding("h1", "Altın", HoldingKind.GOLD, 10.5, Money(30_000_00), Money(3_100_00), LocalDate(2026, 12, 1))),
            shopping = listOf(ShoppingItem("l1", "Süt", "1 lt")),
            netWorthHistory = listOf(NetWorthSnapshot("2026-11", Money(50_000_00), Money(10_000_00))),
        ))
        repo.setMeta("card_label:GARANTI-0000", "Ortak kart")
        repo.setMeta("backup_dir", "/makineye/ozgu")
        return repo
    }

    @Test fun roundTripIntoEmptyDatabase() {
        val source = filledRepo()
        val bytes = BackupCrypto.encrypt(source.exportBackup("2026-12-03T12:00"), "gizli parola".toCharArray())
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("Netflix"), "yedek düz metin içermemeli")

        val target = ErpRepository(EncryptedDb.inMemory())
        target.setMeta("card_label:ISBANK-0000", "silinmeli")
        val result = target.restoreBackup(BackupCrypto.decrypt(bytes, "gizli parola".toCharArray()))

        assertEquals(2, result.statements)
        assertEquals(0, result.failedStatements)
        assertEquals(source.loadStatements(), target.loadStatements())
        assertEquals(source.loadUserData(), target.loadUserData())
        assertEquals("Maaş", target.loadUserData().accounts.single().name, "varlıklar yedekle taşınmalı")
        assertEquals(mapOf("card_label:GARANTI-0000" to "Ortak kart"), target.metaWithPrefix("card_label:"))
        assertNull(target.getMeta("backup_dir"), "makineye özgü ayar taşınmamalı")
    }

    @Test fun wrongPasswordAndTamperingAreRejected() {
        val bytes = BackupCrypto.encrypt(filledRepo().exportBackup("x"), "dogru-parola".toCharArray())
        assertFailsWith<BackupCrypto.WrongPasswordException> { BackupCrypto.decrypt(bytes, "yanlis-parola".toCharArray()) }
        val tampered = bytes.copyOf().also { it[it.size - 5] = (it[it.size - 5].toInt() xor 1).toByte() }
        assertFailsWith<BackupCrypto.WrongPasswordException> { BackupCrypto.decrypt(tampered, "dogru-parola".toCharArray()) }
        assertFailsWith<BackupCrypto.NotABackupException> { BackupCrypto.decrypt("merhaba dünya, bu bir yedek değil".toByteArray(), "x".toCharArray()) }
    }
}

/** Denetim Faz 1: yedekte dil / bildirim ayarı ve okuyucu değiştiyse anahtar taşıma. */
class BackupKeysAndPrefsTest {
    private fun repo() = erp.core.db.ErpRepository(erp.core.db.EncryptedDb.inMemory())

    @Test fun desktopLanguagePrefTravelsWithTheBackup() {
        val a = repo()
        a.setMeta("pref:language", "en")
        a.setMeta("pref:notif_off", "SUGGESTION")
        val b = a.exportBackup("2026-12-08T10:00:00")
        assertEquals("en", b.settings["language"])
        assertEquals("SUGGESTION", b.settings["notif_off"])
        val c = repo()
        c.restoreBackup(b)
        assertEquals("en", c.getMeta("pref:language"))
        assertEquals("SUGGESTION", c.getMeta("pref:notif_off"))
    }

    @Test fun restoreMovesNotesFromOldParserKeys() {
        val raw = "#KISISEL-ERP-CSV 1\nkart;Test;1234\n2026-11-01;MIGROS;10000\n"
        val parsed = erp.core.parse.StatementParsers.parse(raw)
        val newKey = erp.core.budget.txKey(parsed.cardKey(), parsed.transactions.single())
        // Yedek, kartın eski okuyucuda "OTHER-9999" anahtarıyla okunduğu zamandan
        val oldCard = "OTHER-9999"
        val oldTx = "$oldCard|2026-11-01|10000|MIGROS"
        val backup = erp.core.backup.BackupPayload(
            createdAt = "2026-12-08T10:00:00",
            statements = listOf(erp.core.backup.BackupPayload.RawStatement(raw, "2026-12-01T10:00:00",
                erp.core.backup.BackupPayload.ParsedKeys(oldCard, parsed.statementDate.toString(), listOf(oldTx)))),
            userData = UserData(txNotes = mapOf(oldTx to TxNote("market notu"))),
            settings = mapOf("card_label:$oldCard" to "Hesabım"),
        )
        val r = repo()
        r.restoreBackup(backup)
        assertEquals(mapOf(newKey to TxNote("market notu")), r.loadUserData().txNotes)
        assertEquals("Hesabım", r.getMeta("card_label:${parsed.cardKey()}"))
    }
}
