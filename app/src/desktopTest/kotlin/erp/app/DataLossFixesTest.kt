package erp.app

import erp.core.backup.BackupPayload
import erp.core.backup.NewerFormatException
import erp.core.budget.*
import erp.core.io.CsvStatementParser
import erp.core.model.*
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.*

/** İkinci inceleme raporunun veri kaybı maddeleri (3.2, 3.3, 3.4, 3.6, 3.7). */
class DataLossFixesTest {
    private val today = LocalDate(2026, 12, 8)
    private fun statement(bank: Bank, last4: String, cut: LocalDate) = CardStatement(
        bank, last4, cut, cut.plus(DatePeriod(days = 10)), Money(10_000), Money(2_000), Money(0), transactions = emptyList(),
    )
    private fun tx(desc: String, minor: Long) = StatementTransaction(LocalDate(2026, 11, 20), desc, Money(minor), TxType.PURCHASE)
    private fun memoryStore(): Pair<PayloadStore, () -> String?> {
        var disk: String? = null
        return PayloadStore({ disk }, { disk = it }, { "2026-12-08T10:00:00" }) to { disk }
    }

    // ---------------------------------------------------------------- 3.7

    private val noCrypto = object : CryptoPrimitives {
        override fun random(size: Int) = ByteArray(size)
        override fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBytes: Int) = ByteArray(keyBytes)
        override fun aesGcmSeal(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray) = plain + ByteArray(16)
        override fun aesGcmOpen(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray) = sealed.copyOf(sealed.size - 16)
        override fun gzip(data: ByteArray) = data
        override fun gunzip(data: ByteArray) = data
    }

    @Test fun noEmptyBackupAfterRecoveringACorruptFile() {
        var disk: String? = "{bozuk"
        val store = PayloadStore({ disk }, { disk = it }, { "2026-12-08T10:00:00" }, preserveCorrupt = { "kurtarilan.json" })
        val saved = mutableListOf<String>()
        val backup = MobileBackup(store, BackupFormat(noCrypto), { "2026-12-08T10:00:00" }, {}, { ByteArray(0) }, { n, _ -> saved += n; n }, "")
        assertFails { kotlinx.coroutines.runBlocking { backup.backupNow("x".toCharArray(), false) } }
        assertTrue(saved.isEmpty(), "boş yedek yazılmamalı")
        // Veri girildikten (ya da eski yedek geri yüklendikten) sonra yedek alınabilir
        store.saveUserData(UserData(people = listOf(Person("p", "Ali"))))
        kotlinx.coroutines.runBlocking { backup.backupNow("x".toCharArray(), false) }
        assertEquals(listOf("Budget yedek 2026-12-08 10.00.00.erpyedek"), saved, "aynı gün alınan yedekler ayrı adla yazılmalı")
    }

    // ---------------------------------------------------------------- 3.4

    @Test fun cardDeleteKeepsWhatCouldNotBeDeleted() {
        val (payload, _) = memoryStore()
        val store = object : StatementStore by payload {
            override fun delete(st: CardStatement): String? = if (st.statementDate.month.ordinal == 10) error("disk dolu") else payload.delete(st)
        }
        val s = AppState(today, store = store, prefs = payload)
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 10, 11)))
        s.add(statement(Bank.GARANTI, "1234", LocalDate(2026, 11, 11)))
        s.deleteCard("GARANTI-1234")
        assertEquals(listOf(LocalDate(2026, 11, 11)), s.statements.map { it.statementDate }, "silinemeyen ekstre ekranda kalmalı")
        assertTrue(s.notice!!.text.contains("silinemedi"), s.notice!!.text)
    }

    // ---------------------------------------------------------------- 3.6

    @Test fun deletingGroupsCleansReferences() {
        val bill = Bill("b", "Elektrik", BillType.ELECTRICITY, Money(900_00), today, today, paidBy = ME,
            participants = listOf(Participant(ME), Participant("ali")))
        val d = UserData(
            people = listOf(Person("ali", "Ali"), Person("veli", "Veli")),
            bills = listOf(bill),
            goals = listOf(PurchaseGoal("g", "Koltuk", Money(10_000_00), createdAt = today)),
            sales = listOf(SaleItem("s", "Bisiklet", Money(5_000_00), goalId = "g", addedAt = today)),
            accounts = listOf(BankAccount("a", "Vadesiz", balance = Money(0), updatedAt = today)),
            cardPayments = listOf(CardPayment("p", "GARANTI-1234", today, Money(100_00), today, accountId = "a")),
        )
        val people = DataPart.clear(d, setOf(DataPart.PEOPLE))
        assertEquals(listOf("ali"), people.people.map { it.id }, "faturada payı olan kişi kalmalı")
        assertEquals(emptyList(), DataPart.clear(d, setOf(DataPart.PEOPLE, DataPart.BILLS)).people)
        assertNull(DataPart.clear(d, setOf(DataPart.GOALS)).sales.single().goalId)
        assertNull(DataPart.clear(d, setOf(DataPart.ASSETS)).cardPayments.single().accountId)

        val s = AppState(today, d)
        s.deleteGoal(d.goals.single())
        assertNull(s.data.sales.single().goalId)
        s.deleteAccount(d.accounts.single())
        assertNull(s.data.cardPayments.single().accountId)
    }

    // ---------------------------------------------------------------- 3.2

    @Test fun newerFilesAreRefusedNotTruncated() {
        val (store, disk) = memoryStore()
        store.saveUserData(UserData(people = listOf(Person("p", "Ali"))))
        val f = BackupPayload.FORMAT
        val newer = disk()!!.replaceFirst("\"format\": $f", "\"format\": ${f + 1}").replaceFirst("\"format\":$f", "\"format\":${f + 1}")
        assertNotEquals(disk(), newer)
        assertFailsWith<NewerFormatException> { BackupPayload.decode(newer) }

        // Telefondaki veri dosyası daha yeni sürümden: gösterilir ama üzerine yazılmaz, kenara da kopyalanmaz
        var file: String? = newer
        var copied = false
        val s = PayloadStore({ file }, { file = it }, { "x" }, preserveCorrupt = { copied = true; "k.json" })
        assertNotNull(s.writeBlocked)
        assertFalse(copied)
        assertEquals("Ali", s.userData.people.single().name)
        assertFails { s.saveUserData(UserData()) }
        assertEquals(newer, file)
    }

    // ---------------------------------------------------------------- 3.3

    @Test fun rekeyMovesNotesPaymentsAndCycles() {
        val old = statement(Bank.GARANTI, "0000", LocalDate(2026, 11, 11)).copy(transactions = listOf(tx("MIGR0S", 100_00)))
        val new = old.copy(cardLast4 = "1234", transactions = listOf(tx("MIGROS", 100_00)))
        val r = Rekey.of(old, new)
        val d = UserData(
            txNotes = mapOf(txKey("GARANTI-0000", old.transactions[0]) to TxNote("market")),
            cardPayments = listOf(CardPayment("p", "GARANTI-0000", old.statementDate, Money(100_00), today)),
            cardCycles = mapOf("GARANTI-0000" to CardCycle(11, 21)),
        ).rekey(listOf(r))
        assertEquals(TxNote("market"), d.txNotes[txKey("GARANTI-1234", new.transactions[0])])
        assertEquals("GARANTI-1234", d.cardPayments.single().cardKey)
        assertEquals(setOf("GARANTI-1234"), d.cardCycles.keys)
        assertEquals(mapOf("GARANTI-0000" to "GARANTI-1234"), cardRenames(listOf(r)))
    }

    @Test fun phoneCarriesMetadataWhenParsedKeysChange() {
        val (store, disk) = memoryStore()
        val st = store.restore(CsvStatementParser.writeLive("Kart", "1234", "GARANTI-1234", listOf(tx("MIGROS", 100_00))))!!
        val newKey = txKey(st.cardKey(), st.transactions.single())
        // Eski okuyucunun verdiği anahtarlar dosyada; ayarlar ve notlar onlara bağlı
        val oldCard = "OTHER-9999"
        val oldTx = "$oldCard|${st.transactions.single().date}|10000|MIGR0S"
        val p = BackupPayload.decode(disk()!!)
        val raw = p.statements.single()
        val edited = p.copy(
            statements = listOf(raw.copy(parsedAs = BackupPayload.ParsedKeys(oldCard, st.statementDate.toString(), listOf(oldTx)))),
            userData = UserData(txNotes = mapOf(oldTx to TxNote("market"))),
            settings = mapOf("card_label:$oldCard" to "Maaş kartı"),
        ).encode()
        var file: String? = edited
        val reopened = PayloadStore({ file }, { file = it }, { "x" })
        assertEquals(TxNote("market"), reopened.userData.txNotes[newKey])
        assertEquals("Maaş kartı", reopened.cardLabels()[st.cardKey()])
        assertNotEquals(edited, file, "yeni anahtarlar kaydedilmeli")
        assertEquals(TxNote("market"), PayloadStore({ file }, {}, { "x" }).userData.txNotes[newKey])
    }
}
