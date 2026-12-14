package erp.app

import erp.core.db.EncryptedDb
import erp.core.db.ErpRepository
import java.io.File

/**
 * Eski sürümlerin şifreli SQLite veritabanı (erp.db). Artık yalnızca bir kez, yeni veri dosyasına taşımak için
 * açılır ([DesktopData.open]).
 */
class LocalDatabase private constructor(val repo: ErpRepository) {
    fun close() = repo.close()

    companion object {
        fun open(dir: File): LocalDatabase {
            val file = File(dir, "erp.db")
            // Veritabanı varken anahtar yoksa yeni anahtar üretilmez (eski veriler okunamaz hale gelirdi)
            val key = SecretStore.databaseKey(dir, allowCreate = false)
            return LocalDatabase(ErpRepository(EncryptedDb.open(file, key)))
        }
    }
}
