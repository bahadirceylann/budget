package erp.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Gerçek verinin KOPYASIYLA eski SQLite → yeni veri dosyası taşıması. Yalnızca MIGRATE_DIR ortam değişkeni bir
 * kopya klasörünü gösterirse çalışır (erp.db ve bin/ içermeli); asıl uygulama klasörüne dokunmaz.
 */
class RealDesktopMigrationTest {
    @Test
    fun migratesCopyOfRealDatabase() {
        val dir = System.getenv("MIGRATE_DIR")?.let(::File)?.takeIf { File(it, "erp.db").exists() } ?: return
        val before = LocalDatabase.open(dir).let { db ->
            try { db.repo.exportBackup(DesktopData.now()) } finally { db.close() }
        }
        val first = DesktopData.open(dir)
        println("Bildirimler: ${first.notices}")
        assertTrue(File(dir, DesktopData.LEGACY_DB_MOVED).exists())
        assertTrue(!File(dir, "erp.db").exists())
        val again = DesktopData.open(dir).store
        println("Ekstre ${again.statements.size} / eski ham metin ${before.statements.size}, abonelik ${again.userData.subscriptions.size}, fatura ${again.userData.bills.size}, ayar ${again.export("x").settings.keys}")
        assertEquals(before.userData, again.userData)
        assertEquals(before.statements.map { it.rawText }.toSet(), again.export("x").statements.map { it.rawText }.toSet())
        assertEquals(before.settings, again.export("x").settings)
    }
}
