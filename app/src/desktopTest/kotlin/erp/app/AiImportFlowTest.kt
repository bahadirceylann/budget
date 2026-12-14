package erp.app

import erp.core.ai.AiTransport
import erp.core.ai.JvmAiTransport
import erp.core.model.Bank
import erp.core.model.TxType
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Dosya içe aktarma → yapay zekâ → kayıt akışı (sahte model yanıtıyla; gerçek anahtar varsa gerçek belgelerle de). */
class AiImportFlowTest {
    private val today = LocalDate(2026, 12, 15)

    private class MemoryKeys(var key: String?) : AiKeyStore {
        override fun load() = key
        override fun save(key: String?) { this.key = key }
    }

    /** OpenRouter yanıtı gibi: içerik JSON metni, maliyet usage içinde. */
    private fun reply(content: String) = buildJsonObject {
        put("choices", buildJsonArray { add(buildJsonObject { put("message", buildJsonObject { put("role", "assistant"); put("content", content) }) }) })
        put("usage", buildJsonObject { put("cost", 0.001) })
    }.toString()

    private fun statementJson(total: String) = """
        {"document_type":"card_statement","bank":"Akbank Axess","card_last4":"4321","statement_date":"2026-12-08",
         "due_date":"2026-12-18","total_debt":"$total","minimum_payment":"300.00","previous_balance":"0",
         "credit_limit":null,"available_limit":null,"monthly_interest_rate":null,"transactions":[
          {"date":"2026-11-20","description":"MIGROS SANAL MARKET ISTANBUL TR","merchant":"Migros Sanal Market","amount":"700.00","type":"purchase","account":"credit_card","installment":null,"pending":false,"category":"MARKET"},
          {"date":"2026-11-22","description":"SHELL KADIKOY","merchant":"Shell","amount":"800.00","type":"purchase","account":"credit_card","installment":null,"pending":false,"category":"FUEL"}
         ]}"""

    private fun setup(transport: AiTransport): Triple<AppState, () -> PayloadStore, FileImporter> {
        var disk: String? = null
        val blobs = mutableMapOf<String, String>()
        fun open() = PayloadStore({ disk }, { disk = it }, { "2026-12-15T10:00:00" }, blobs = object : PayloadStore.BlobStore {
            override fun names() = blobs.keys.toList()
            override fun read(name: String) = blobs.getValue(name)
            override fun write(name: String, content: String) { blobs[name] = content }
            override fun delete(name: String) { blobs.remove(name) }
        })
        val store = open()
        val state = AppState(today, store.userData, persist = store::saveUserData, store = store, prefs = store)
        state.ai = AiService(MemoryKeys("sk-or-v1-test-anahtar-0000")) { transport }
        val files = mapOf("ekstre.pdf" to "%PDF-1.4 sahte".encodeToByteArray())
        val importer = FileImporter(pdfTexts = { { emptyList() } }, readBytes = { files[it] }, discard = {})
        return Triple(state, ::open, importer)
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 120_000
        while (!cond()) {
            check(System.currentTimeMillis() < until) { "zaman aşımı: $what" }
            Thread.sleep(50)
        }
        Thread.sleep(100)
    }

    @Test
    fun matchingStatementIsSavedAndSurvivesReload() {
        val (state, reopen, importer) = setup { reply(statementJson("1500.00")) }
        javax.swing.SwingUtilities.invokeAndWait { importer.open(state, listOf("ekstre.pdf")) }
        waitFor("ekstre") { state.statements.isNotEmpty() }
        val st = state.statements.single()
        assertEquals(Bank.AKBANK, st.bank)
        assertEquals("4321", st.cardLast4)
        // Yeniden açılışta ham metinden (StoredStatementParser) aynı ekstre çıkar
        val again = reopen().statements.single()
        assertEquals(st.transactions, again.transactions)
        assertEquals("FUEL", again.transactions[1].bankCategory)
        assertEquals("Migros Sanal Market", state.merchantName(st.transactions[0].description))
        assertEquals(0.001, state.ai!!.spentUsd, 1e-9)
    }

    @Test
    fun mismatchOpensPreviewInsteadOfSaving() {
        val (state, _, importer) = setup { reply(statementJson("1600.00")) }
        javax.swing.SwingUtilities.invokeAndWait { importer.open(state, listOf("ekstre.pdf")) }
        waitFor("önizleme") { state.dialog != null }
        val d = assertIs<Dialog.AiStatement>(state.dialog)
        assertTrue(!d.reading.check!!.ok)
        assertTrue(state.statements.isEmpty())
    }

    @Test
    fun accountTransfersAreNotCardSpending() {
        val json = """{"document_type":"mixed_activity","bank":"Enpara","card_last4":null,"statement_date":null,"due_date":null,"total_debt":null,
            "minimum_payment":null,"previous_balance":null,"credit_limit":null,"available_limit":null,"monthly_interest_rate":null,"transactions":[
            {"date":"2026-12-14","description":"Kredi kartı - UBER","merchant":"Uber","amount":"168.00","type":"purchase","account":"credit_card","installment":null,"pending":false,"category":"TRANSPORT"},
            {"date":"2026-12-14","description":"Vadesiz TL - Giden Transfer","merchant":"Transfer","amount":"-669.34","type":"transfer","account":"bank_account","installment":null,"pending":false,"category":"OTHER"}]}"""
        val (state, _, importer) = setup { reply(json) }
        javax.swing.SwingUtilities.invokeAndWait { importer.open(state, listOf("ekstre.pdf")) }
        waitFor("pencere") { state.dialog != null }
        val d = assertIs<Dialog.ScreenshotImport>(state.dialog)
        assertEquals(listOf(TxType.PURCHASE), d.results.flatMap { it.transactions }.map { it.type })
        assertTrue("kart harcaması sayılmadı" in state.notice!!.text, state.notice!!.text)
    }

    @Test
    fun offlineFallsBackToLocalReaderWithNote() {
        val (state, _, importer) = setup { throw erp.core.ai.AiOfflineException() }
        javax.swing.SwingUtilities.invokeAndWait { importer.open(state, listOf("ekstre.pdf")) }
        waitFor("bildirim") { state.notice?.text?.contains("cihazdaki okuyucu") == true }
    }

    /** Gerçek anahtar ve belgelerle (ücretli, birkaç sent): STATEMENTS_DIR ve OPENROUTER_API_KEY verilirse çalışır. */
    @Test
    fun realDocumentsThroughTheImporter() {
        val dir = System.getenv("STATEMENTS_DIR")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val key = System.getenv("OPENROUTER_API_KEY")?.takeIf { it.isNotBlank() } ?: return
        val pick = dir.listFiles().orEmpty().filter { f -> f.name.startsWith("AHMET") || f.name.startsWith("Donemici") || f.name == "IMG_1847.PNG" }
        val (state, reopen, _) = setup(JvmAiTransport({ key }))
        val importer = FileImporter(pdfTexts = { { emptyList() } }, readBytes = { File(it).readBytes() }, discard = {}, aiImage = ::imageForAi)
        javax.swing.SwingUtilities.invokeAndWait { importer.open(state, pick.map { it.absolutePath }) }
        waitFor("gerçek belgeler") { state.dialog != null || state.notice?.text?.contains("okunuyor") == false }
        println("Bildirim: ${state.notice?.text}")
        println("Ekstreler: ${state.statements.map { "${it.bank} ${it.cardLast4} ${it.statementDate} ${it.totalDebt.format()} (${it.transactions.size})" }}")
        println("Pencere: ${state.dialog} sırada ${state.pendingDialogs}")
        println("Maliyet: ${state.ai!!.spentUsd}")
        val isbank = assertNotNull(state.statements.firstOrNull { it.bank == Bank.ISBANK })
        assertEquals(isbank.transactions, reopen().statements.first { it.bank == Bank.ISBANK }.transactions)
        assertIs<Dialog.ScreenshotImport>(state.dialog)
    }
}
