package erp.android

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import erp.app.Reminder
import erp.core.text.tr
import java.time.LocalDate
import java.time.ZoneId

/**
 * Ödeme hatırlatmalarını Android'in alarm servisiyle önceden zamanlar; uygulama kapalıyken de gelir (iOS'taki
 * yerel bildirimlerin karşılığı). Her zamanlamada eskiler iptal edilip yeniden kurulur. Liste uygulamanın özel
 * tercihlerinde saklanır: telefon yeniden başlayınca alarmlar silindiği için [BootReceiver] oradan yeniden kurar.
 */
object AndroidReminders {
    private const val HOUR = 10
    private const val PREFS = "reminders"
    private const val LIST = "list"
    private const val COUNT = "count"
    private const val TITLE = "title"
    private const val CHANNEL_NAME = "channel"
    private const val CHANNEL = "payments"
    internal const val EXTRA_ID = "id"
    internal const val EXTRA_TEXT = "text"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Yeni listeyi kaydeder ve alarmları yeniden kurar. */
    fun reschedule(c: Context, list: List<Reminder>) {
        prefs(c).edit()
            // Bildirim uygulama kapalıyken gösterilir: başlık uygulamanın seçili dilinde şimdiden saklanır
            .putString(TITLE, tr("Budget · ödeme hatırlatması", "Budget · payment reminder"))
            .putString(CHANNEL_NAME, tr("Ödeme hatırlatmaları", "Payment reminders"))
            .putString(LIST, list.joinToString("\n") { r -> listOf(r.id, r.date.toString(), r.text.replace('\n', ' ').replace('\t', ' ')).joinToString("\t") })
            .apply()
        schedule(c, list.map { Triple(it.id, LocalDate.parse(it.date.toString()), it.text) })
    }

    /** Telefon yeniden başlayınca ya da uygulama güncellenince kayıtlı listeden yeniden kurar. */
    fun restore(c: Context) {
        val list = prefs(c).getString(LIST, null).orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 3) null else runCatching { Triple(p[0], LocalDate.parse(p[1]), p[2]) }.getOrNull()
        }
        schedule(c, list)
    }

    private fun intent(c: Context, i: Int, id: String? = null, text: String? = null) =
        Intent(c, ReminderReceiver::class.java).setAction("erp.android.REMINDER.$i").apply {
            id?.let { putExtra(EXTRA_ID, it) }
            text?.let { putExtra(EXTRA_TEXT, it) }
        }

    private fun schedule(c: Context, list: List<Triple<String, LocalDate, String>>) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val p = prefs(c)
        // Önceki alarmlar iptal edilir
        repeat(p.getInt(COUNT, 0)) { i ->
            PendingIntent.getBroadcast(c, i, intent(c, i), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                am.cancel(it); it.cancel()
            }
        }
        val now = System.currentTimeMillis()
        var n = 0
        list.forEach { (id, date, text) ->
            val at = date.atTime(HOUR, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            // Saati geçmiş hatırlatma kurulmaz (iOS'ta da tarihi geçen tetikleyici çalmaz)
            if (at <= now) return@forEach
            val pi = PendingIntent.getBroadcast(c, n, intent(c, n, id, text), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            schedule(am, at, pi)
            n++
        }
        p.edit().putInt(COUNT, n).apply()
    }

    /**
     * iOS'taki gibi saat 10:00'da çalsın. Tam zamanlı alarm izni varsa (Android 12–13'te kendiliğinden verilir)
     * telefon uykudayken de tam saatinde; yoksa (Android 14+ yeni kurulum) 10:00–10:10 arasında. Esnek alarm
     * (setAndAllowWhileIdle) bir saate kadar kaydırılabildiği için kullanılmaz.
     */
    private fun schedule(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); return }
        }
        am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi)
    }

    private const val WINDOW_MS = 10 * 60 * 1000L

    /** Android 13 ve üzeri bildirim izni istenmeli mi (izin yok)? */
    fun needsPermission(c: Context) = Build.VERSION.SDK_INT >= 33 &&
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    internal fun show(c: Context, id: String, text: String) {
        if (needsPermission(c)) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val p = prefs(c)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, p.getString(CHANNEL_NAME, null) ?: "Ödeme hatırlatmaları", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = android.app.Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(p.getString(TITLE, null) ?: "Budget")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id.hashCode(), n)
    }
}

/** Zamanı gelen hatırlatmayı bildirim olarak gösterir. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(AndroidReminders.EXTRA_ID) ?: return
        val text = intent.getStringExtra(AndroidReminders.EXTRA_TEXT) ?: return
        AndroidReminders.show(context, id, text)
    }
}

/** Telefon yeniden başlayınca ya da uygulama güncellenince alarmlar silinir: kayıtlı listeden yeniden kurulur. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            AndroidReminders.restore(context)
        }
    }
}
