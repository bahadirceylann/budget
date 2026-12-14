package erp.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import erp.core.ai.Action
import erp.core.ai.DocumentAi
import erp.core.budget.SpendCategory
import erp.core.model.Bank
import erp.core.model.CardStatement
import erp.core.model.Money
import erp.core.model.StatementTransaction
import erp.core.model.TxType
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** Yapay zekâ ekranları çizilirken çökmesin (SHOT_DIR verilirse PNG'ler oraya yazılır). */
class AiScreensRenderTest {
    private val today = LocalDate(2026, 12, 15)

    private fun state(): AppState {
        val st = CardStatement(Bank.ENPARA, "4907", LocalDate(2026, 12, 10), LocalDate(2026, 12, 21), Money(38_572_73), Money(7_715_00), Money(12_439_10),
            transactions = listOf(
                StatementTransaction(LocalDate(2026, 12, 1), "MIGROS SANAL MARKET", Money(2_500_00), TxType.PURCHASE, bankCategory = "MARKET"),
                StatementTransaction(LocalDate(2026, 12, 3), "SHELL KADIKOY", Money(1_800_00), TxType.PURCHASE, bankCategory = "FUEL"),
            ))
        return AppState(today).apply {
            add(st)
            ai = AiService(object : AiKeyStore { var k: String? = "sk-or-v1-deneme-1234"; override fun load() = k; override fun save(key: String?) { k = key } }) { AiTransportStub }
            assistant.messages += AssistantSession.Message(true, "Dün 250 TL benzin aldım")
            assistant.messages += AssistantSession.Message(false, "Kaydetmemi ister misiniz?",
                listOf(AssistantSession.ActionCard(Action.CardSpend(null, null, LocalDate(2026, 12, 14), "Benzin", Money(250_00), SpendCategory.FUEL))))
        }
    }

    private object AiTransportStub : erp.core.ai.AiTransport { override suspend fun post(body: String) = error("ağ yok") }

    private fun shoot(s: AppState, name: String) {
        val scene = ImageComposeScene(1280, 900, Density(1f)) { App(s) }
        scene.render(0)
        for (t in 1..20) scene.render(t * 50_000_000L)
        val bytes = scene.render(1_100_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
        System.getenv("SHOT_DIR")?.let { File(it).apply { mkdirs() }.resolve("$name.png").writeBytes(bytes) }
        scene.close()
    }

    @Test
    fun screensRender() {
        val s = state()
        s.screen = Screen.ASSISTANT; shoot(s, "asistan")
        s.screen = Screen.OVERVIEW; shoot(s, "genel")
        s.screen = Screen.SETTINGS; shoot(s, "ayarlar")
        val reading = DocumentAi.Reading(DocumentAi.DocType.CARD_STATEMENT, Bank.ENPARA, "Enpara", "4907", s.statements.first(),
            DocumentAi.Check(Money(38_572_73), Money(38_472_73), false), emptyList(), emptyList(), emptyList(), emptyMap(), 0.008)
        s.dialog = Dialog.AiStatement("ekstre.pdf", reading); shoot(s, "onizleme")
        s.dialog = Dialog.Receipts(listOf(DocumentAi.Tx(StatementTransaction(today, "A101", Money(345_50), TxType.PURCHASE), "A101", SpendCategory.MARKET, "cash", false)))
        shoot(s, "fis")
        s.ai!!.setKey(null); s.dialog = null
        s.screen = Screen.ASSISTANT; shoot(s, "asistan-anahtarsiz")
    }
}
