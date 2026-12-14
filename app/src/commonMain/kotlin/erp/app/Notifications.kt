package erp.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import erp.app.screens.backupLabel
import erp.app.screens.backupNeedsAttention
import erp.app.ui.Ico
import erp.app.ui.Semantic
import erp.app.ui.fmt
import erp.app.ui.gradient
import erp.app.ui.icon
import erp.app.ui.short
import erp.core.budget.CardSchedule
import erp.core.budget.Detector
import erp.core.budget.cardKey
import erp.core.text.tr
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** Ayarlar › Bildirim ayarları'nda tek tek açılıp kapatılabilen bildirim türleri. */
enum class NotificationType(private val trTitle: String, private val enTitle: String, private val trHint: String, private val enHint: String, val icon: ImageVector) {
    OVERDUE("Gecikmiş ödemeler", "Overdue payments", "Son günü geçmiş kart ödemeleri ve faturalar", "Card payments and bills past their due date", Ico.Alert),
    CARD_DUE("Kart ödemeleri", "Card payments", "Son ödemeye 3 gün kala", "3 days before the due date", Ico.Card),
    BILL_DUE("Faturalar", "Bills", "Son ödemeye 3 gün kala", "3 days before the due date", Ico.Receipt),
    SUBSCRIPTION("Abonelik yenilemeleri", "Subscription renewals", "Tahsilattan 3 gün önce", "3 days before the charge", Ico.Repeat),
    TRIAL("Deneme süresi bitişleri", "Free trial endings", "Ücretli döneme geçmeden önce", "Before the paid period starts", Ico.Clock),
    STATEMENT("Yeni ekstre", "New statement", "Kesilmiş ama henüz yüklenmemiş ekstreler", "Statements issued but not yet imported", Ico.Folder),
    BUDGET("Bütçe aşımı", "Budget exceeded", "Bir kategori aylık sınırını geçince", "When a category goes over its monthly limit", Ico.Wallet),
    GOAL("Satın alma hedefleri", "Purchase goals", "Hedef tarihi geçen planlar", "Plans past their target date", Ico.Target),
    BACKUP("Yedekleme hatırlatması", "Backup reminder", "Uzun süredir yedek alınmadıysa", "When no backup has been taken for a while", Ico.Shield),
    SUGGESTION("Abonelik önerileri", "Subscription suggestions", "Ekstrelerde bulunan olası abonelikler", "Possible subscriptions found in statements", Ico.Sparkle);

    val title get() = tr(trTitle, enTitle)
    val hint get() = tr(trHint, enHint)
}

/**
 * Bildirim merkezindeki bir satır. Kayıtlı değildir: her açılışta verilerden yeniden hesaplanır,
 * [id] yalnızca "görüldü" bilgisini tutmak için kullanılır.
 */
data class AppNotification(
    val id: String,
    val type: NotificationType,
    val kind: Kind,
    val title: String,
    val body: String,
    val icon: ImageVector,
    val color: Color,
    /** Dokununca gidilecek sayfa ya da açılacak pencere. */
    val open: (AppState) -> Unit = {},
) {
    enum class Kind(private val trLabel: String, private val enLabel: String) {
        URGENT("Acil", "Urgent"), REMINDER("Hatırlatma", "Reminders"), INFO("Bilgi", "For your information");

        val label get() = tr(trLabel, enLabel)
    }
}

/** Görülmüş abonelik önerilerinin [AppState.seenNotifications] içindeki ön eki. */
const val SUGGESTION_KEY = "subkey|"

/** Öncelik sırasıyla: gecikenler ve bugün/yarın ödenecekler, sonra hatırlatmalar, en son bilgiler. Kapatılmış türler gelmez. */
fun notifications(state: AppState): List<AppNotification> {
    val today = state.today
    val out = mutableListOf<AppNotification>()
    fun whenText(days: Int) = when {
        days < -1 -> tr("${-days} gün gecikti", "${-days} days overdue")
        days == -1 -> tr("Dün son gündü", "Was due yesterday")
        days == 0 -> tr("Bugün son gün", "Due today")
        days == 1 -> tr("Yarın", "Tomorrow")
        else -> tr("$days gün sonra", "In $days days")
    }

    // 1) Ödemeler: gecikmiş kart ve faturalar, önümüzdeki 3 gün içindeki ödemeler ve deneme bitişleri
    paymentEvents(state, today.plus(DatePeriod(days = -45)), today.plus(DatePeriod(days = 3)))
        .filter { !it.done && it.kind != PayEvent.Kind.INCOME && it.kind != PayEvent.Kind.CUTOFF }
        // Abonelikler kendiliğinden tahsil edilir; geçmiş tarihlileri gecikme sayılmaz
        .filter { it.date >= today || it.kind == PayEvent.Kind.CARD || it.kind == PayEvent.Kind.BILL }
        .forEach { e ->
            val days = today.daysUntil(e.date)
            val overdue = days < 0
            val type = when {
                overdue -> NotificationType.OVERDUE
                e.kind == PayEvent.Kind.CARD -> NotificationType.CARD_DUE
                e.kind == PayEvent.Kind.BILL -> NotificationType.BILL_DUE
                e.kind == PayEvent.Kind.TRIAL -> NotificationType.TRIAL
                else -> NotificationType.SUBSCRIPTION
            }
            val target = when (e.kind) {
                PayEvent.Kind.CARD -> Screen.OVERVIEW
                PayEvent.Kind.BILL -> Screen.BILLS
                else -> Screen.SUBSCRIPTIONS
            }
            out += AppNotification(
                // Kimlik dile ve kart takma adına bağlı olmasın: kayıt kimliği (yoksa başlık) kullanılır
                id = "pay|${e.kind}|${e.bill?.id ?: e.statement?.cardKey() ?: e.subscription?.id ?: e.title}|${e.date}" + if (overdue) "|late" else "",
                type = type,
                kind = if (overdue || days == 0) AppNotification.Kind.URGENT else AppNotification.Kind.REMINDER,
                title = e.title,
                body = whenText(days) + (e.amountText?.let { " · $it" } ?: ""),
                icon = if (overdue) Ico.Alert else e.icon,
                color = if (overdue) Semantic.danger else e.color,
                open = { it.screen = target },
            )
        }

    // 2) Kesilmiş ama henüz yüklenmemiş ekstreler
    state.latest.forEach { c ->
        val next = CardSchedule.upcoming(c, state.cardCycle(c.cardKey()), today, state.cardHistory(c.cardKey())).firstOrNull()?.cut ?: return@forEach
        if (next < today) out += AppNotification(
            id = "stmt|${c.cardKey()}|$next",
            type = NotificationType.STATEMENT,
            kind = AppNotification.Kind.REMINDER,
            title = tr("${state.cardName(c)}: yeni ekstre kesildi", "${state.cardName(c)}: new statement issued"),
            body = tr("${next.short()} kesimli ekstre henüz yüklenmedi.", "The statement cut on ${next.short()} hasn't been imported yet."),
            icon = Ico.Folder, color = c.bank.gradient[1],
            open = { it.openSettings(SettingsPage.DATA) },
        )
    }

    // 3) Bütçe aşımları
    if (state.data.budgets.isNotEmpty()) {
        val plan = state.monthPlan()
        plan.overLimit.forEach { cat ->
            val spent = plan.spentByCategory[cat] ?: return@forEach
            val limit = plan.limits[cat] ?: return@forEach
            out += AppNotification(
                id = "budget|${plan.month}|$cat",
                type = NotificationType.BUDGET,
                kind = AppNotification.Kind.REMINDER,
                title = tr("${cat.label} bütçesi aşıldı", "${cat.label} budget exceeded"),
                body = tr("${spent.fmt()} harcandı · sınır ${limit.fmt()}", "${spent.fmt()} spent · limit ${limit.fmt()}"),
                icon = cat.icon, color = Semantic.danger,
                open = { it.screen = Screen.PLAN },
            )
        }
    }

    // 4) Tarihi geçen satın alma hedefleri
    state.data.goals.filter { g ->
        g.isOpen && !g.usesInstallments && !g.remaining.isZero && g.targetDate.let { it != null && it < today }
    }.forEach { g ->
        out += AppNotification(
            id = "goal|${g.id}|${g.targetDate}",
            type = NotificationType.GOAL,
            kind = AppNotification.Kind.REMINDER,
            title = tr("${g.name}: hedef tarih geçti", "${g.name}: target date passed"),
            body = tr("Kalan ${g.remaining.fmt()} · tarihi ya da aylık birikimi güncelleyin", "${g.remaining.fmt()} left · update the date or monthly saving"),
            icon = Ico.Target, color = Semantic.warning,
            open = { it.screen = Screen.GOALS },
        )
    }

    // 5) Yedekleme
    if (state.backup != null && backupNeedsAttention(state.backupStatus, today)) out += AppNotification(
        id = "backup|${state.backupStatus?.lastBackup ?: "never"}|${today.toEpochDays() / 7}",
        type = NotificationType.BACKUP,
        kind = AppNotification.Kind.REMINDER,
        title = tr("Yedek almanın zamanı", "Time to back up"),
        body = backupLabel(state.backupStatus, today).replaceFirstChar { it.uppercase() },
        icon = Ico.Shield, color = Semantic.warning,
        open = { it.openSettings(SettingsPage.DATA) },
    )

    // 6) Bulunan abonelik önerileri
    // Kimlik önerilerden oluşur; okundu/silindi öneri bazında tutulur. Okunduktan sonra kimlik değişmez (bildirim
    // kutuda kalır); yalnızca daha önce görülmemiş bir öneri gelince yeniden okunmamış olur
    // Öneri bildirimi kapalıysa (varsayılan) tüm ekstreleri taramaya gerek yok
    val suggestions = if (state.isNotificationEnabled(NotificationType.SUGGESTION)) Detector.subscriptions(state.statements, state.data) else emptyList()
    if (suggestions.isNotEmpty()) out += AppNotification(
        id = "subs|" + suggestions.map { it.key }.sorted().joinToString(","),
        type = NotificationType.SUGGESTION,
        kind = AppNotification.Kind.INFO,
        title = tr("${suggestions.size} olası abonelik bulundu", "${suggestions.size} possible subscriptions found"),
        body = suggestions.take(3).joinToString(", ") { it.name } + if (suggestions.size > 3) "…" else "",
        icon = Ico.Repeat, color = Color(0xFF6E56CF),
        open = { it.screen = Screen.SUBSCRIPTIONS },
    )

    return out.filter { state.isNotificationEnabled(it.type) && !state.isNotificationDismissed(it.id) }.sortedBy { it.kind.ordinal }
}
