package erp.core

import erp.core.ai.DocumentAi
import erp.core.ai.JvmAiTransport
import erp.core.ai.OpenRouter
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Gerçek belgelerin yapay zekâyla uçtan uca okunması (ücretli: OpenRouter'a gider). Kişisel veri içerdiği için
 * dosyalar repoda tutulmaz. Yalnızca klasör ve anahtar verilince çalışır:
 *   OPENROUTER_API_KEY=… ./gradlew :core:jvmTest --rerun --tests erp.core.RealAiDocumentsTest \
 *     -Dstatements.dir=/klasor "-Dai.groups=IMG_1843+IMG_1844+IMG_1845+IMG_1846" -i
 * ai.groups: aynı ekranın örtüşen görüntüleri tek istekte gider ("+" ile, gruplar "," ile ayrık); diğer her dosya
 * tek başına. ai.only: yalnızca adında bu metin geçen işi çalıştırır.
 */
class RealAiDocumentsTest {
    @Test
    fun readAllWithAi() {
        val dir = System.getProperty("statements.dir") ?: return
        val key = System.getenv("OPENROUTER_API_KEY")?.takeIf { it.isNotBlank() } ?: return
        val only = System.getProperty("ai.only")
        val today = kotlinx.datetime.LocalDate(2026, 12, 15)
        val transport = JvmAiTransport({ key }, "Budget test")
        val files = File(dir).listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedBy { it.name }
        val groups = System.getProperty("ai.groups").orEmpty().split(',').filter { it.isNotBlank() }.map { it.split('+').map(String::trim) }
        val grouped = groups.flatten().toSet()
        val jobs = mutableListOf<Pair<String, List<File>>>()
        groups.forEach { g -> files.filter { f -> g.any { f.name.startsWith(it) } }.takeIf { it.isNotEmpty() }?.let { jobs += g.joinToString("+") to it } }
        files.filter { f -> grouped.none { f.name.startsWith(it) } }.forEach { jobs += it.name to listOf(it) }
        var cost = 0.0
        var txCount = 0
        val failures = mutableListOf<String>()
        for ((name, fs) in jobs) {
            if (only != null && only !in name) continue
            val input = when {
                fs.all { it.extension.lowercase() in setOf("png", "jpg", "jpeg") } ->
                    DocumentAi.Input.Images(fs.map { OpenRouter.Part.Image(it.readBytes(), if (it.extension.lowercase() == "png") "image/png" else "image/jpeg") })
                fs.single().extension.lowercase() == "pdf" -> DocumentAi.Input.Pdf(fs.single().readBytes())
                else -> continue
            }
            val started = System.currentTimeMillis()
            val r = runBlocking { DocumentAi.read(transport, input, today) }
            cost += r.costUsd ?: 0.0
            println("== $name  (${(System.currentTimeMillis() - started) / 1000.0} sn, \$${r.costUsd})")
            println("   ${r.type} ${r.bankName} → ${r.bank} *${r.cardLast4} ${r.warnings}")
            fun line(it: erp.core.model.StatementTransaction) =
                "   · ${it.date} ${it.amount.format(false).padStart(10)} ${it.type.name.padEnd(12)} ${it.installment?.let { i -> "${i.current}/${i.total}" } ?: "   "} ${it.description} → ${r.merchants[it.description] ?: ""} [${it.bankCategory}]"
            r.statement?.let { st ->
                val c = r.check!!
                println("   EKSTRE ${st.statementDate} son ödeme ${st.dueDate} borç ${st.totalDebt} asgari ${st.minimumPayment} önceki ${st.previousBalance} hesaplanan ${c.computed} tutuyor=${c.ok} işaret düzeltildi=${c.fixedPreviousSign} işlem ${st.transactions.size}")
                if (!c.ok) failures += "$name: ekstre toplamı tutmadı (fark ${c.difference})"
                txCount += st.transactions.size
                st.transactions.forEach { println(line(it)) }
            }
            if (r.cardActivity.isNotEmpty()) println("   KART HAREKETLERİ ${r.cardActivity.size}")
            r.cardActivity.forEach { println(line(it)) }
            if (r.accountActivity.isNotEmpty()) println("   HESAP HAREKETLERİ ${r.accountActivity.size}")
            r.accountActivity.forEach { println(line(it)) }
            r.receipts.forEach { println("   FİŞ ${it.tx.date} ${it.tx.amount} ${it.merchant}") }
            txCount += r.cardActivity.size + r.accountActivity.size
        }
        println("TOPLAM işlem $txCount, maliyet \$${"%.4f".format(cost)}")
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
