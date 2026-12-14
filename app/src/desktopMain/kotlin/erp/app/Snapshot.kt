package erp.app

import erp.core.budget.cardKey
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.datetime.toKotlinLocalDate
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType

/**
 * Geliştirme aracı: her ekranı (ve hızlı işlem pencerelerini) pencere açmadan PNG olarak çizer.
 * ./gradlew :app:snapshot -Pout=/klasor -Ptheme=dark
 */
fun main(args: Array<String>) {
    val out = File(args.firstOrNull() ?: "build/snapshots").apply { mkdirs() }
    val theme = when (args.getOrNull(1)) { "dark" -> ThemeMode.DARK; "light" -> ThemeMode.LIGHT; else -> ThemeMode.SYSTEM }
    val demo = args.getOrNull(2)?.let { File(it).readText() }?.let(erp.core.budget.UserData::decode)
    val store = DesktopData.open().store
    val state = AppState(java.time.LocalDate.now().toKotlinLocalDate(), initialData = demo ?: store.userData, initialTheme = theme, store = object : StatementStore by store { override fun setCardState(cardKey: String, state: String?) {} }, backup = SnapshotBackup)
        .apply { store.statements.forEach(::add) }
    val suffix = if (theme == ThemeMode.DARK) "-dark" else ""

    fun shoot(name: String, height: Int = 1500) {
        val scene = ImageComposeScene(1440, height, Density(1f)) { App(state) }
        // Animasyonların bitmiş hâlini çizmek için zamanı ilerlet
        scene.render(0)
        for (t in 1..40) scene.render(t * 50_000_000L)
        val bytes = scene.render(2_100_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
        File(out, "$name$suffix.png").writeBytes(bytes)
        scene.close()
    }

    for (s in Screen.entries) {
        state.screen = s
        shoot("${s.ordinal + 1}-${s.name.lowercase()}")
    }
    state.screen = Screen.TRANSACTIONS
    state.cardFilters = state.latest.take(2).map { it.cardKey() }.toSet()
    shoot("9-transactions-filtered", 900)
    state.cardFilters = emptySet()
    state.screen = Screen.OVERVIEW
    state.dialog = Dialog.Palette
    shoot("7-palette", 900)
    state.dialog = Dialog.Notifications
    shoot("7b-notifications", 900)
    // Biri okunmuş, biri silinmiş (yalnızca bellekte)
    notifications(state).let { n -> n.firstOrNull()?.let { state.markNotificationsSeen(listOf(it.id)) }; n.getOrNull(1)?.let { state.dismissNotifications(listOf(it.id)) } }
    shoot("7c-notifications-read", 900)
    // Kaydırma anı: ilk satır sola (sil) ve ikinci satır sağa (okundu) sürüklenirken, bırakılmadan
    fun drag(name: String, from: Offset, to: Offset) {
        val scene = ImageComposeScene(1440, 900, Density(1f)) { App(state) }
        for (t in 0..40) scene.render(t * 50_000_000L)
        var time = 2_100_000_000L
        scene.sendPointerEvent(PointerEventType.Press, from)
        for (i in 1..12) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(from.x + (to.x - from.x) * i / 12, from.y))
            time += 16_000_000L; scene.render(time)
        }
        for (i in 1..10) { time += 50_000_000L; scene.render(time) }
        File(out, "$name$suffix.png").writeBytes(scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        // Bırak: eylem gerçekten uygulanır (sonraki görüntüler sonucu gösterir)
        scene.sendPointerEvent(PointerEventType.Release, to)
        for (i in 1..20) { time += 50_000_000L; scene.render(time) }
        scene.close()
    }
    drag("7f-notifications-swipe-unread", Offset(1150f, 185f), Offset(1330f, 185f))
    shoot("7g-notifications-after-unread", 900)
    drag("7e-notifications-swipe-read", Offset(1150f, 241f), Offset(1330f, 241f))
    drag("7d-notifications-swipe-delete", Offset(1200f, 185f), Offset(1010f, 185f))
    state.dialog = Dialog.SubscriptionForm(state.data.subscriptions.firstOrNull())
    shoot("8-subscription-form", 900)
    // Pasif kart görünümü (yalnızca bellekte, kaydedilmez)
    state.dialog = null
    state.latestAll.lastOrNull()?.let { state.setCardActive(it.cardKey(), false) }
    state.screen = Screen.STATEMENTS
    shoot("11-statements-inactive", 760)
    state.screen = Screen.OVERVIEW
    shoot("12-overview-inactive", 760)
    state.latestAll.lastOrNull()?.let { state.setCardActive(it.cardKey(), null) }
    // Satın alma planı: veri yoksa yalnızca bellekte örnek hedefler (kaydedilmez)
    if (state.data.goals.isEmpty()) state.update { d ->
        val t = state.today
        d.copy(goals = listOf(
            erp.core.budget.PurchaseGoal("d1", "Koltuk takımı", erp.core.model.Money(45_000_00), erp.core.budget.GoalCategory.FURNITURE,
                targetDate = kotlinx.datetime.LocalDate(t.year + 1, 6, 30), priority = erp.core.budget.GoalPriority.HIGH,
                deposits = listOf(erp.core.budget.GoalDeposit(t, erp.core.model.Money(8_000_00))), createdAt = t),
            erp.core.budget.PurchaseGoal("d2", "MacBook Air", erp.core.model.Money(62_000_00), erp.core.budget.GoalCategory.ELECTRONICS,
                targetDate = kotlinx.datetime.LocalDate(t.year + 1, 3, 1), installments = 12, createdAt = t),
            erp.core.budget.PurchaseGoal("d3", "Diş tedavisi", erp.core.model.Money(12_500_00), erp.core.budget.GoalCategory.HEALTH,
                monthlySaving = erp.core.model.Money(2_500_00), createdAt = t),
            erp.core.budget.PurchaseGoal("d4", "Kulaklık", erp.core.model.Money(4_500_00), erp.core.budget.GoalCategory.ELECTRONICS,
                status = erp.core.budget.GoalStatus.BOUGHT, doneDate = t, paidAmount = erp.core.model.Money(3_990_00), createdAt = t),
        ))
    }
    if (state.data.subscriptions.isEmpty() && state.data.bills.isEmpty()) state.update { d ->
        val t = state.today
        d.copy(
            subscriptions = listOf(
                erp.core.budget.Subscription("ds1", "Netflix", erp.core.model.Money(229_99), renewalAnchor = kotlinx.datetime.LocalDate(t.year, t.month, 1).let { kotlinx.datetime.LocalDate(it.year, it.month, 12) }, category = erp.core.budget.SubscriptionCategory.VIDEO),
                erp.core.budget.Subscription("ds2", "iCloud 200 GB", erp.core.model.Money(109_99), renewalAnchor = kotlinx.datetime.LocalDate(t.year, t.month, 7), category = erp.core.budget.SubscriptionCategory.CLOUD),
            ),
            bills = listOf(erp.core.budget.Bill("db1", "Elektrik", erp.core.budget.BillType.ELECTRICITY, erp.core.model.Money(850_00), kotlinx.datetime.LocalDate(t.year, t.month, 1), kotlinx.datetime.LocalDate(t.year, t.month, 18))),
        )
    }
    state.screen = Screen.SUBSCRIPTIONS
    shoot("16-subscriptions-demo", 1100)
    state.screen = Screen.BILLS
    shoot("17-bills-demo", 900)
    state.screen = Screen.CALENDAR
    shoot("18-calendar-demo", 1000)
    state.screen = Screen.GOALS
    shoot("13-goals", 1700)
    state.screen = Screen.PLAN
    shoot("14-plan-goals", 1100)
    state.dialog = Dialog.GoalForm(null, "Koltuk takımı")
    shoot("15-goal-form", 1000)
    state.dialog = Dialog.Backup()
    shoot("10-backup", 1000)
    state.dialog = null
    println("Kaydedildi: ${out.absolutePath}")
}

/** Ekran görüntüsü için dosyaya dokunmayan sahte yedek servisi. */
private object SnapshotBackup : BackupService {
    override fun status() = BackupService.Status(null, false, System.getProperty("user.home") + "/Library/Mobile Documents/com~apple~CloudDocs/Kişisel ERP Yedekleri", false)
    override suspend fun backupNow(password: CharArray?, remember: Boolean): String? = null
    override fun setAuto(enabled: Boolean) {}
    override fun chooseFolder(): String? = null
    override fun forgetPassword() {}
    override fun pickBackupFile(onPicked: (String) -> Unit) {}
    override fun restore(path: String, password: CharArray) = error("yok")
}
