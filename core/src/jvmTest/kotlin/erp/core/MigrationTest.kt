package erp.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import erp.core.budget.*
import erp.core.db.ErpDatabase
import erp.core.db.ErpRepository
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import java.io.File
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** Sürüm 1 veritabanı (ilk yayımlanan şema) açılınca yeni tablolar eklenmeli, eski veri korunmalı. */
class MigrationTest {
    @Test
    fun version1DatabaseIsMigrated() {
        val file = File.createTempFile("erp-v1", ".db").apply { delete(); deleteOnExit() }
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            val sql = javaClass.getResource("/schema-v1.sql")!!.readText().lines().joinToString("\n") { it.substringBefore("--") }
            sql.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { c.createStatement().execute(it) }
            c.createStatement().execute("INSERT INTO subscription VALUES ('s1','Netflix',22999,'TRY','MONTHLY','2026-11-05','VIDEO',NULL,1,NULL,'')")
            c.createStatement().execute("PRAGMA user_version = 1")
        }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.path}", Properties(), ErpDatabase.Schema)
        val repo = ErpRepository(driver)
        val loaded = repo.loadUserData()
        assertEquals("Netflix", loaded.subscriptions.single().name)
        assertEquals(null, loaded.subscriptions.single().trialEnd)

        val withPlan = loaded.copy(
            incomes = listOf(Income("i1", "Maaş", Money(4_500_000), 15)),
            budgets = mapOf(SpendCategory.FOOD to Money(600_000)),
            categoryRules = mapOf("ESINTI CAFE" to SpendCategory.FOOD),
            txNotes = mapOf("k" to TxNote("iş yemeği", listOf("iş", "ali"))),
            cardPayments = listOf(CardPayment("p1", "GARANTI-8022", LocalDate(2026, 11, 10), Money(100_00), LocalDate(2026, 11, 18), accountId = "a1")),
            accounts = listOf(BankAccount("a1", "Maaş", balance = Money(5_000_00), updatedAt = LocalDate(2026, 12, 1))),
            shopping = listOf(ShoppingItem("l1", "Süt")),
            subscriptions = loaded.subscriptions.map { it.copy(trialEnd = LocalDate(2026, 12, 14)) },
            cardCycles = mapOf("GARANTI-8022" to CardCycle(15, 25)),
            goals = listOf(
                PurchaseGoal("g1", "Koltuk", Money(45_000_00), GoalCategory.FURNITURE, LocalDate(2027, 6, 30), installments = 6,
                    deposits = listOf(GoalDeposit(LocalDate(2026, 12, 1), Money(5_000_00))), createdAt = LocalDate(2026, 12, 3)),
                PurchaseGoal("g2", "Gözlük", Money(8_000_00), GoalCategory.HEALTH, monthlySaving = Money(2_000_00),
                    status = GoalStatus.BOUGHT, doneDate = LocalDate(2026, 12, 2), paidAmount = Money(7_500_00), createdAt = LocalDate(2026, 11, 1)),
            ),
        )
        repo.saveUserData(withPlan, loaded)
        assertEquals(withPlan, ErpRepository(JdbcSqliteDriver("jdbc:sqlite:${file.path}", Properties(), ErpDatabase.Schema)).loadUserData())
        assertEquals(5L, ErpDatabase.Schema.version)
    }
}
