package erp.core

import erp.core.parse.StatementParsers
import erp.core.pdf.PdfTextExtractor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Gerçek ekstrelerle uçtan uca test. Kişisel veri içerdiği için PDF'ler repoda tutulmaz;
 * çalıştırmak için: ./gradlew :core:jvmTest -Dstatements.dir=/ekstre/klasoru
 */
class RealStatementsTest {
    @Test
    fun allStatementsReconcile() {
        val dir = System.getProperty("statements.dir") ?: return
        val pdfs = File(dir).listFiles { f -> f.extension.equals("pdf", true) }.orEmpty()
        assertTrue(pdfs.isNotEmpty(), "Klasörde PDF yok: $dir")
        val failures = mutableListOf<String>()
        for (pdf in pdfs.sortedBy { it.name }) {
            val st = StatementParsers.parse(PdfTextExtractor.extract(pdf))
            println(buildString {
                appendLine("== ${pdf.name} → ${st.bank.displayName} *${st.cardLast4} kesim ${st.statementDate} son ödeme ${st.dueDate}")
                appendLine("   borç ${st.totalDebt}  hesaplanan ${st.computedDebt}  asgari ${st.minimumPayment}  işlem ${st.transactions.size}")
                appendLine("   harcama ${st.purchases}  iade ${st.refunds}  ödeme ${st.payments}  faiz ${st.interest}  vergi ${st.taxes}")
                appendLine("   limit ${st.creditLimit} kullanılabilir ${st.availableLimit} oranlar ${st.rates}")
                st.transactions.filter { it.installment != null || it.foreign != null || it.bankCategory != null }.take(5)
                    .forEach { appendLine("   · $it") }
            })
            if (!st.reconciles) failures += "${pdf.name}: ${st.computedDebt} ≠ ${st.totalDebt}"
        }
        if (failures.isNotEmpty()) fail("Tutmayan ekstreler:\n" + failures.joinToString("\n"))
    }
}

class RealDetectionTest {
    @Test
    fun printSuggestions() {
        val dir = System.getProperty("statements.dir") ?: return
        val sts = File(dir).listFiles { f -> f.extension.equals("pdf", true) }.orEmpty()
            .map { StatementParsers.parse(PdfTextExtractor.extract(it)) }
        val data = erp.core.budget.UserData()
        erp.core.budget.Detector.subscriptions(sts, data).forEach { println("ABONELİK  ${it.name} ${it.amount} ${it.paymentMethod} ${it.lastDate}") }
        erp.core.budget.Detector.bills(sts, data).forEach { println("FATURA    ${it.title} ${it.type} ${it.amount} ${it.date}") }
    }
}
