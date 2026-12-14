package erp.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import erp.core.text.tr

/** Uygulama kilidi: açık mı, şu an kilitli mi ve boşta kalma süresi (denetim raporu 6.1: AppState'ten ayrıldı). */
class LockController(private val prefs: Prefs, val lock: AppLock?, private val notify: (String) -> Unit) {
    var enabled by mutableStateOf(runCatching { prefs.get("lock") == "1" }.getOrDefault(false))
        private set

    /** Kilitliyken içerik çizilmez, yalnızca kilit ekranı görünür. */
    var locked by mutableStateOf(enabled && lock != null)

    /**
     * Duvar saati: monoton saat (System.nanoTime) macOS uykusunda ilerlemez; kapak kapatılıp sabah açılan Mac
     * "birkaç dakikadır boşta" sayılıp kilitsiz açılırdı. Testte değiştirilebilir.
     */
    internal var wallClock: () -> kotlin.time.Instant = { kotlin.time.Clock.System.now() }
    private var lastActivity = wallClock()

    /** Fare, dokunma ya da klavye etkinliği: boşta kalma süresini sıfırlar. */
    fun touch() {
        if (locked) return
        lastActivity = wallClock()
    }

    /** Kilit açıksa ve [minutes] dakikadır (uykuda geçen süre dahil) işlem yapılmadıysa kilitler. */
    fun lockIfIdle(minutes: Int = 10) {
        if (enabled && !locked && (wallClock() - lastActivity).inWholeMinutes >= minutes) locked = true
    }

    fun setLockEnabled(on: Boolean) {
        enabled = on
        // Kaydedilemediyse hata bildirimi başarı mesajıyla ezilmesin
        if (!persistOrNotify(notify) { prefs.set("lock", if (on) "1" else null) }) return
        val l = lock
        notify(if (on && l != null) tr("Uygulama kilidi açık: ${l.whenAsked} ${l.method} istenir", "App lock on: ${l.method} is asked ${l.whenAsked}") else tr("Uygulama kilidi kapatıldı", "App lock turned off"))
    }
}
