package erp.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.sqlite.mc.SQLiteMCSqlCipherConfig
import java.io.File
import java.util.Properties

/**
 * SQLCipher 4 biçiminde şifreli SQLite veritabanı. Anahtar 32 baytlık rastgele bir değerdir
 * (parola değil); bu yüzden KDF adımı atlanır ve dosya açılışı hızlıdır.
 */
object EncryptedDb {
    const val KEY_BYTES = 32

    fun open(file: File, key: ByteArray): SqlDriver {
        require(key.size == KEY_BYTES) { "Anahtar $KEY_BYTES bayt olmalı" }
        file.parentFile?.mkdirs()
        val props: Properties = SQLiteMCSqlCipherConfig.getV4Defaults().withRawUnsaltedKey(key).build().toProperties()
        props["foreign_keys"] = "true"
        // Arka plan işleri (otomatik yedek, geri yükleme) ile arayüz aynı anda yazarsa SQLITE_BUSY yerine kısa süre beklensin
        props["busy_timeout"] = "5000"
        return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", props, ErpDatabase.Schema)
    }

    /** Testler ve geçici kullanım için bellekte, şifresiz. */
    fun inMemory(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { this["foreign_keys"] = "true" }, ErpDatabase.Schema)
}
