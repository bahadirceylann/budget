package erp.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import erp.core.budget.Subscription
import erp.core.db.EncryptedDb
import erp.core.db.ErpDatabase
import erp.core.db.ErpRepository
import erp.core.model.Money
import kotlinx.datetime.LocalDate
import java.io.File
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Claude denetim raporu Faz 3: 5.2 şema v5 yabancı anahtarları. */
class ClaudeAuditPhase3Test {
    @Test
    fun migrationDropsOrphanRowsAndKeepsOwnedOnes() {
        val file = File.createTempFile("erp-v1-fk", ".db").apply { delete(); deleteOnExit() }
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            val sql = javaClass.getResource("/schema-v1.sql")!!.readText().lines().joinToString("\n") { it.substringBefore("--") }
            sql.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { c.createStatement().execute(it) }
            c.createStatement().execute("INSERT INTO subscription VALUES ('s1','Netflix',22999,'TRY','MONTHLY','2026-11-05','VIDEO',NULL,1,NULL,'')")
            c.createStatement().execute("INSERT INTO subscription_price VALUES ('s1',0,'2026-01-05',19999)")
            c.createStatement().execute("INSERT INTO subscription_price VALUES ('yok',0,'2026-01-05',100)")
            c.createStatement().execute("PRAGMA user_version = 1")
        }
        val props = Properties().apply { this["foreign_keys"] = "true" }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.path}", props, ErpDatabase.Schema)
        val count = { t: String -> driver.executeQuery(null, "SELECT count(*) FROM $t", { c -> c.next(); app.cash.sqldelight.db.QueryResult.Value(c.getLong(0)!!) }, 0).value }
        assertEquals(1L, count("subscription_price"))
        assertEquals(1, ErpRepository(driver).loadUserData().subscriptions.single().priceHistory.size)
    }

    @Test
    fun childRowsCannotOutliveTheirParent() {
        val driver = EncryptedDb.inMemory()
        val repo = ErpRepository(driver)
        assertFailsWith<Exception> {
            driver.execute(null, "INSERT INTO goal_deposit VALUES ('yok', 0, '2026-12-01', 100)", 0)
        }
        val data = repo.loadUserData()
        val sub = Subscription("s1", "Müzik", Money(9_999), renewalAnchor = LocalDate(2026, 1, 5))
        repo.saveUserData(data.copy(subscriptions = listOf(sub)), data)
        driver.execute(null, "INSERT INTO subscription_price VALUES ('s1', 0, '2026-01-05', 100)", 0)
        driver.execute(null, "DELETE FROM subscription WHERE id = 's1'", 0)
        val left = driver.executeQuery(null, "SELECT count(*) FROM subscription_price", { c -> c.next(); app.cash.sqldelight.db.QueryResult.Value(c.getLong(0)!!) }, 0).value
        assertEquals(0L, left)
    }
}
