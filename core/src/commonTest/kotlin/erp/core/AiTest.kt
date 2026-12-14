package erp.core

import erp.core.ai.Action
import erp.core.ai.Assistant
import erp.core.ai.AiTransport
import erp.core.ai.DocumentAi
import erp.core.ai.FinanceView
import erp.core.ai.MonthlyDigest
import erp.core.ai.OpenRouter
import erp.core.budget.SpendCategory
import erp.core.budget.UserData
import erp.core.model.Bank
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import erp.core.parse.StatementParsers
import erp.core.parse.StoredStatementParser
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiTest {
    private val today = LocalDate(2026, 12, 15)
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun statementReconcilesAndKeepsMerchantAndCategory() {
        val r = DocumentAi.interpret(obj("""
            {"document_type":"card_statement","bank":"QNB Enpara.com","card_last4":"1234","statement_date":"2026-12-10",
             "due_date":"2026-12-20","total_debt":"1150.00","minimum_payment":"230.00","previous_balance":"500.00",
             "credit_limit":"20000","available_limit":"18850","monthly_interest_rate":"3.75","transactions":[
              {"date":"2026-11-20","description":"MIGROS SANAL MARKET ISTANBUL","merchant":"Migros Sanal Market","amount":"700.00","type":"purchase","account":"credit_card","installment":null,"pending":false,"category":"MARKET"},
              {"date":"2026-11-25","description":"ODEME - TESEKKUR EDERIZ","merchant":"Ödeme","amount":"500.00","type":"payment","account":"credit_card","installment":null,"pending":false,"category":"OTHER"},
              {"date":"2026-11-26","description":"TEKNOSA (2/6)","merchant":"Teknosa","amount":"450.00","type":"purchase","account":"credit_card","installment":"2/6","pending":false,"category":"HOME"}
             ]}"""), today)
        val st = assertNotNull(r.statement)
        assertEquals(Bank.ENPARA, st.bank)
        assertTrue(r.check!!.ok)
        assertEquals(Money(-500_00), st.transactions[1].amount, "ödeme işareti eksi olmalı")
        assertEquals(TxType.PAYMENT, st.transactions[1].type)
        assertEquals(2, st.transactions[2].installment?.current)
        assertEquals("MARKET", st.transactions[0].bankCategory)
        assertEquals("Migros Sanal Market", r.merchants["MIGROS SANAL MARKET ISTANBUL"])
        assertEquals(SpendCategory.MARKET, erp.core.budget.Categorizer.categorize(st.transactions[0]))
        assertEquals(3.75, st.rates?.purchaseMonthly)
    }

    @Test
    fun previousBalanceSignIsFixedByReconciliation() {
        // İş Bankası borcu eksi gösterir: model önceki bakiyeyi "-500" okuyabiliyor
        val (prev, check) = DocumentAi.reconcile(Money(-500_00), Money(650_00), Money(1150_00))
        assertEquals(Money(500_00), prev)
        assertTrue(check.ok)
        assertTrue(check.fixedPreviousSign)
        // Hiçbir yolla tutmuyorsa fark bildirilir, işaret değişmez
        val (p2, c2) = DocumentAi.reconcile(Money(500_00), Money(600_00), Money(1150_00))
        assertEquals(Money(500_00), p2)
        assertFalse(c2.ok)
        assertEquals(Money(50_00), c2.difference)
    }

    @Test
    fun mixedActivitySplitsAccountTransfersFromCardSpending() {
        val r = DocumentAi.interpret(obj("""
            {"document_type":"mixed_activity","bank":"Enpara","card_last4":null,"statement_date":null,"due_date":null,"total_debt":null,
             "minimum_payment":null,"previous_balance":null,"credit_limit":null,"available_limit":null,"monthly_interest_rate":null,"transactions":[
              {"date":"2026-12-14","description":"UBER","merchant":"Uber","amount":"168.00","type":"purchase","account":"credit_card","installment":null,"pending":true,"category":"TRANSPORT"},
              {"date":"2026-12-14","description":"UBER","merchant":"Uber","amount":"168.00","type":"purchase","account":"credit_card","installment":null,"pending":true,"category":"TRANSPORT"},
              {"date":"2026-12-13","description":"Kredi kartı borç ödemesi","merchant":"Kart ödemesi","amount":"2000.00","type":"payment","account":"bank_account","installment":null,"pending":false,"category":"OTHER"},
              {"date":"2026-12-12","description":"FAST Ali Veli","merchant":"Ali Veli","amount":"300.00","type":"transfer","account":"bank_account","installment":null,"pending":false,"category":"OTHER"},
              {"date":"2026-12-01","description":"Maaş","merchant":"Maaş","amount":"-40000.00","type":"transfer","account":"bank_account","installment":null,"pending":false,"category":"OTHER"},
              {"date":"2026-12-05","description":"Elektrik faturası","merchant":"Enerjisa","amount":"850.00","type":"purchase","account":"bank_account","installment":null,"pending":false,"category":"BILLS"}
             ]}"""), today)
        assertNull(r.statement)
        assertEquals(2, r.cardActivity.size, "aynı gün iki Uber iki ayrı işlem")
        assertEquals(4, r.accountActivity.size)
        val types = r.accountActivity.associate { it.description to it.type }
        assertEquals(TxType.PAYMENT, types["Kredi kartı borç ödemesi"])
        assertEquals(TxType.PAYMENT, types["FAST Ali Veli"], "aktarım harcama sayılmaz")
        assertEquals(TxType.PAYMENT, types["Maaş"], "giren para iade sayılmaz")
        assertEquals(TxType.PURCHASE, types["Elektrik faturası"])
    }

    @Test
    fun overlapInstructionOnlyForSeveralImages() {
        val one = DocumentAi.prompt(DocumentAi.Input.Images(listOf(OpenRouter.Part.Image(byteArrayOf(1), "image/png"))), today)
        val two = DocumentAi.prompt(DocumentAi.Input.Images(List(2) { OpenRouter.Part.Image(byteArrayOf(1), "image/png") }), today)
        assertFalse("ÖRTÜŞEBİLİR" in one)
        assertTrue("ÖRTÜŞEBİLİR" in two)
    }

    @Test
    fun aiStatementIsStoredAndReadBackDeterministically() {
        val st = CardStatement(
            bank = Bank.AKBANK, cardLast4 = "9876", statementDate = LocalDate(2026, 12, 1), dueDate = LocalDate(2026, 12, 11),
            totalDebt = Money(1000_00), minimumPayment = Money(200_00), previousBalance = Money.ZERO,
            transactions = listOf(StatementTransaction(LocalDate(2026, 11, 20), "A101", Money(1000_00), TxType.PURCHASE, bankCategory = "MARKET")),
        )
        val raw = StoredStatementParser.write(st)
        assertEquals(st, StatementParsers.parse(raw))
    }

    @Test
    fun requestCarriesSchemaAndPdf() {
        val body = obj(DocumentAi.request(DocumentAi.Input.Pdf(byteArrayOf(37, 80, 68, 70)), today))
        assertEquals(OpenRouter.MODEL, body["model"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("file", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(body["response_format"].toString().contains("bank_document"))
    }

    private fun view(statements: List<CardStatement>, data: UserData = UserData()) = FinanceView(
        today, statements, statements.filter { it.liveOf == null }, data,
        cardName = { "Kart ${it.substringAfter('-')}" }, nextDue = { it.dueDate }, fx = { m, _ -> m },
    )

    private val card = CardStatement(
        bank = Bank.GARANTI, cardLast4 = "1111", statementDate = LocalDate(2026, 12, 5), dueDate = LocalDate(2026, 12, 16),
        totalDebt = Money(3000_00), minimumPayment = Money(600_00), previousBalance = Money.ZERO,
        transactions = listOf(
            StatementTransaction(LocalDate(2026, 12, 2), "MIGROS", Money(1000_00), TxType.PURCHASE),
            StatementTransaction(LocalDate(2026, 12, 3), "SHELL", Money(2000_00), TxType.PURCHASE),
        ),
    )

    /** Sırayla verilen yanıtları döner, gelen istekleri saklar. */
    private class Fake(vararg replies: String) : AiTransport {
        val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<JsonObject>()
        override suspend fun post(body: String): String {
            requests += Json.parseToJsonElement(body).jsonObject
            return queue.removeFirst()
        }
    }

    private fun toolCall(name: String, args: String) = """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
        {"id":"c1","type":"function","function":{"name":"$name","arguments":${Json.encodeToString(kotlinx.serialization.serializer<String>(), args)}}}]}}],"usage":{"cost":0.001}}"""
    private fun text(t: String) = """{"choices":[{"message":{"role":"assistant","content":"$t"}}],"usage":{"cost":0.0005}}"""

    @Test
    fun assistantAnswersFromToolResults() = runTest {
        val fake = Fake(toolCall("harcamalar", """{"baslangic":"2026-12-01","bitis":"2026-12-15","kategori":"MARKET"}"""), text("Bu ay markete 1.000,00 TL harcadınız."))
        val history = mutableListOf<JsonObject>()
        val turn = Assistant(fake).send(view(listOf(card)), history, "Bu ay markete ne kadar harcadım?")
        assertEquals("Bu ay markete 1.000,00 TL harcadınız.", turn.text)
        assertTrue(turn.actions.isEmpty())
        // Araç sonucu ikinci istekte modele gitti: uygulamanın hesapladığı toplam
        val toolMsg = fake.requests[1]["messages"]!!.jsonArray.last { it.jsonObject["role"]!!.jsonPrimitive.content == "tool" }
        assertTrue("1.000,00 TL" in toolMsg.toString(), toolMsg.toString())
        assertTrue(fake.requests[0]["tools"]!!.jsonArray.isNotEmpty())
        assertEquals(0.0015, turn.costUsd, 1e-9)
    }

    @Test
    fun writeToolsOnlyPropose() = runTest {
        val fake = Fake(toolCall("nakit_harcama_ekle", """{"tarih":"2026-12-14","aciklama":"Simit","tutar":"25","kategori":"FOOD"}"""), text("Onayınıza sundum."))
        val turn = Assistant(fake).send(view(listOf(card)), mutableListOf(), "dün nakit 25 tl simit", quick = true)
        val a = turn.actions.single() as Action.CashSpend
        assertEquals(Money(25_00), a.amount)
        assertEquals(LocalDate(2026, 12, 14), a.date)
        assertEquals(SpendCategory.FOOD, a.category)
        assertTrue("HIZLI GİRİŞ" in fake.requests[0].toString())
    }

    @Test
    fun digestWarnsAboutDueCardAndLimit() {
        val data = UserData(budgets = mapOf(SpendCategory.FUEL to Money(1500_00)))
        val d = MonthlyDigest.compute(view(listOf(card), data))
        assertEquals(Money(3000_00), d.spent)
        assertTrue(d.alerts.any { "Akaryakıt" in it.text && it.level == MonthlyDigest.Level.WARN }, d.alerts.toString())
        assertTrue(d.alerts.any { "son ödemesine 1 gün" in it.text }, d.alerts.toString())
    }

    @Test
    fun bankNamesAreRecognised() {
        assertEquals(Bank.ISBANK, Bank.fromName("Türkiye İş Bankası"))
        assertEquals(Bank.ENPARA, Bank.fromName("QNB Finansbank Enpara.com"))
        assertEquals(Bank.TEB, Bank.fromName("TEB"))
        assertNull(Bank.fromName("Tebrikler"))
        assertEquals(Bank.YAPIKREDI, Bank.fromName("Yapı Kredi"))
    }
}
