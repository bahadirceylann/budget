package erp.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import erp.core.budget.cardKey
import erp.core.text.tr
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * Ödeme hatırlatmaları ve bildirim merkezinin okundu / silindi / kapalı kayıtları
 * (denetim raporu 6.1: AppState'ten ayrıldı). Bildirimler saklanmaz, verilerden yeniden hesaplanır; burada yalnızca kimlikler tutulur.
 */
class ReminderService(private val state: AppState, private val prefs: Prefs) {
    /** Okunmuş bildirim kimlikleri ("notif_seen" anahtarı: önceki sürümlerde görülenler okunmuş sayılır). */
    var seen by mutableStateOf(loadIds("notif_seen"))
        private set

    /** Silinmiş bildirimler: aynı kimlikle yeniden oluşsa da gösterilmez (durumu değişince kimliği de değişir). */
    var dismissed by mutableStateOf(loadIds("notif_dismissed"))
        private set

    /** Kapatılmış bildirim türleri (Ayarlar › Bildirim ayarları). */
    var disabled by mutableStateOf(loadDisabled())
        private set

    /** Hatırlatma bildirimleri (sistem bildirimi) açık mı. */
    var enabled by mutableStateOf(runCatching { prefs.get("notify") != "0" }.getOrDefault(true))
        private set

    private fun loadIds(key: String) = runCatching { prefs.get(key)?.split('\n')?.filter { it.isNotBlank() }?.toSet() }.getOrNull() ?: emptySet()

    /** Hiç seçim yapılmadıysa abonelik önerileri kapalı başlar (öneriler Abonelikler sayfasında zaten görünür). */
    private fun loadDisabled(): Set<String> =
        runCatching { prefs.get("notif_off")?.split(',')?.filter { it.isNotBlank() && it != "-" }?.toSet() }.getOrNull()
            ?: setOf(NotificationType.SUGGESTION.name)

    /** Yedek geri yüklendikten sonra ayarlar yeniden okunur. */
    fun reloadDisabled() { disabled = loadDisabled() }

    /** Abonelik önerileri tek tek hatırlanır: biri eklenip kaldırılınca kalanlar yeniden bildirilmez. */
    private fun expand(ids: Collection<String>) = ids.flatMap { id ->
        if (id.startsWith("subs|")) id.removePrefix("subs|").split(',').filter { it.isNotBlank() && it != "known" }.map { SUGGESTION_KEY + it }
        else listOf(id)
    }

    private fun covers(set: Set<String>, id: String): Boolean =
        id in set || (id.startsWith("subs|") && id != "subs|known" &&
            id.removePrefix("subs|").split(',').filter { it.isNotBlank() }.let { keys -> keys.isNotEmpty() && keys.all { SUGGESTION_KEY + it in set } })

    fun isRead(id: String) = covers(seen, id) || covers(dismissed, id)
    fun isDismissed(id: String) = covers(dismissed, id)

    private fun rememberIds(key: String, current: Set<String>, ids: Collection<String>): Set<String> {
        val next = current + expand(ids)
        if (next == current) return current
        // Artık listede olmayan eski kimlikler birikmesin
        return next.toList().takeLast(300).toSet().also { v -> bestEffort { prefs.set(key, v.joinToString("\n")) } }
    }

    fun markSeen(ids: Collection<String>) { seen = rememberIds("notif_seen", seen, ids) }

    /** Okunmuş bildirimi yeniden okunmamış yapar (Gmail'deki gibi). */
    fun markUnread(ids: Collection<String>) {
        val next = seen - expand(ids).toSet() - ids.toSet()
        if (next == seen) return
        seen = next
        bestEffort { prefs.set("notif_seen", next.joinToString("\n")) }
    }

    /** Bildirimleri siler (silinen okunmuş da sayılır). */
    fun dismiss(ids: Collection<String>) {
        markSeen(ids)
        dismissed = rememberIds("notif_dismissed", dismissed, ids)
    }

    fun isEnabled(t: NotificationType) = t.name !in disabled

    fun setEnabled(t: NotificationType, on: Boolean) {
        disabled = if (on) disabled - t.name else disabled + t.name
        persistOrNotify(state::notify) { prefs.set("notif_off", disabled.joinToString(",").ifEmpty { "-" }) }
    }

    fun setRemindersEnabled(on: Boolean) {
        enabled = on
        persistOrNotify(state::notify) { prefs.set("notify", if (on) null else "0") }
    }

    /** Bildirim merkezi ve kilit ekranında görünür: kilit ya da tutar gizleme açıksa tutar yazılmaz. */
    private val showAmount get() = !state.hideAmounts && !state.lockEnabled

    private fun whenText(days: Int) = when (days) { 0 -> tr("bugün", "today"); 1 -> tr("yarın", "tomorrow"); else -> tr("$days gün sonra", "in $days days") }

    private fun dueEvents(days: Int) = paymentEvents(state, state.today, state.today.plus(DatePeriod(days = days)))
        .filter { !it.done && it.kind != PayEvent.Kind.INCOME && it.kind != PayEvent.Kind.CUTOFF }

    /** Bildirim gösterilecek ödemeler: son ödemesine 2 gün ya da daha az kalanlar (bugün daha önce bildirilmeyenler). */
    fun pending(): List<Pair<String, String>> {
        if (runCatching { prefs.get("notify") == "0" }.getOrDefault(false)) return emptyList()
        val today = state.today
        val stamp = prefs.get("notified")?.split('\n').orEmpty()
        val sent = if (stamp.firstOrNull() == today.toString()) stamp.drop(1).toSet() else emptySet()
        val show = showAmount
        val due = dueEvents(2)
            .map { e -> "${e.kind}|${e.title}|${e.date}" to "${e.title} ${whenText(today.daysUntil(e.date))}" + (e.amountText?.takeIf { show }?.let { " — $it" } ?: "") }
            .filter { it.first !in sent }
        if (due.isNotEmpty()) bestEffort { prefs.set("notified", (listOf(today.toString()) + sent + due.map { it.first }).joinToString("\n")) }
        return due
    }

    /**
     * Önceden zamanlanacak ödeme hatırlatmaları (uygulama kapalıyken de gelsin diye; iOS). Her ödeme için son ödemeye
     * 2 gün kala ve son ödeme günü birer hatırlatma; tarihi bugünden önce olanlar alınmaz, en çok [limit] tane.
     */
    fun upcoming(days: Int = 45, limit: Int = 60): List<Reminder> {
        if (!enabled) return emptyList()
        val today = state.today
        val show = showAmount
        return dueEvents(days)
            .flatMap { e ->
                listOf(e.date.minus(DatePeriod(days = 2)), e.date).filter { it >= today }.distinct().map { fire ->
                    val left = fire.daysUntil(e.date)
                    Reminder(
                        id = "pay|${e.kind}|${e.bill?.id ?: e.statement?.cardKey() ?: e.subscription?.id ?: e.title}|${e.date}|$left",
                        date = fire,
                        text = "${e.title} ${whenText(left)}" + (e.amountText?.takeIf { show }?.let { " — $it" } ?: ""),
                    )
                }
            }
            .sortedBy { it.date }
            .take(limit)
    }
}
