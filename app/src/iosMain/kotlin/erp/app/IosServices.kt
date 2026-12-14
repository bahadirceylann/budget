@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package erp.app

import erp.core.text.tr
import platform.Foundation.NSDateComponents
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.LocalAuthentication.LABiometryTypeFaceID
import platform.LocalAuthentication.LABiometryTypeTouchID
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * Face ID / Touch ID, olmazsa iPhone parolası (sistemin kendi penceresi). [authenticate] engelleyicidir:
 * arka plan iş parçacığında çağrılır (BlockingDispatcher).
 */
class IosLock : AppLock {
    override fun available(): Boolean = LAContext().canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null)

    override fun authenticate(reason: String): Boolean {
        val ctx = LAContext()
        if (!ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null)) return false
        val sem = dispatch_semaphore_create(0)
        val result = BooleanArray(1)
        ctx.evaluatePolicy(LAPolicyDeviceOwnerAuthentication, localizedReason = reason) { ok, _ ->
            result[0] = ok
            dispatch_semaphore_signal(sem)
        }
        dispatch_semaphore_wait(sem, DISPATCH_TIME_FOREVER)
        return result[0]
    }

    private val biometry: String? get() {
        val ctx = LAContext()
        ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null)
        return when (ctx.biometryType) {
            LABiometryTypeFaceID -> "Face ID"
            LABiometryTypeTouchID -> "Touch ID"
            else -> null
        }
    }

    override val method: String get() = biometry?.let { tr("$it ya da iPhone parolası", "$it or your iPhone passcode") }
        ?: tr("iPhone parolası", "your iPhone passcode")

    override val whenAsked: String get() = tr("açılışta ve uygulamaya her dönüşte", "at launch and every time you come back to the app")

    override val unavailableHint: String get() =
        tr("Bu iPhone'da parola ayarlı değil. Ayarlar › Face ID ve Parola'dan bir parola belirleyin.",
            "No passcode is set on this iPhone. Set one in Settings › Face ID & Passcode.")
}

/**
 * Ödeme hatırlatmalarını iOS'un yerel bildirimleri olarak önceden zamanlar; uygulama kapalıyken de gelir.
 * Her zamanlamada eskiler silinip yeniden kurulur (iOS en çok 64 bekleyen bildirim tutar; ortak kod 60 ile sınırlar).
 */
object IosReminders {
    private const val HOUR = 10

    fun reschedule(state: AppState) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.removeAllPendingNotificationRequests()
        val list = state.upcomingReminders()
        if (list.isEmpty()) return
        val title = tr("Budget · ödeme hatırlatması", "Budget · payment reminder")
        // İzin daha önce verildiyse/reddedildiyse soru yeniden çıkmaz; yalnızca ilk hatırlatma kurulurken sorulur
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { granted, _ ->
            if (!granted) return@requestAuthorizationWithOptions
            list.forEach { r ->
                val content = UNMutableNotificationContent().apply {
                    setTitle(title)
                    setBody(r.text)
                    setSound(UNNotificationSound.defaultSound)
                }
                val comps = NSDateComponents().apply {
                    year = r.date.year.toLong()
                    month = (r.date.month.ordinal + 1).toLong()
                    day = r.date.day.toLong()
                    hour = HOUR.toLong()
                }
                // Tarihi geçmiş tetikleyici hiç çalmaz (yıl da belirtildiği için yeniden eşleşmez)
                val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(comps, repeats = false)
                center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(r.id, content, trigger), null)
            }
        }
    }
}

/**
 * Uygulamanın arka plana gidip gelmesi: kilit, tarih, Ayarlar uygulamasıyla eşleme ve hatırlatmalar.
 * Arka plana geçince kilit açıksa kilitlenir; geri dönünce doğrulama istenir.
 */
object IosLifecycle {
    private var observing = false
    private var wasInBackground = true   // ilk açılış da "öne gelme" sayılır

    fun observe(state: AppState) {
        if (observing) return
        observing = true
        // Gözlemci kurulmadan önce uygulama zaten etkinleştiyse ilk doğrulamayı burada başlat
        if (platform.UIKit.UIApplication.sharedApplication.applicationState == platform.UIKit.UIApplicationState.UIApplicationStateActive) {
            wasInBackground = false
            if (state.locked) state.unlockRequest++
        }
        val nc = NSNotificationCenter.defaultCenter
        val main = NSOperationQueue.mainQueue
        nc.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, main) { _ ->
            wasInBackground = true
            current?.let { s ->
                if (s.lockEnabled && s.lock != null) s.locked = true
                IosReminders.reschedule(s)
            }
        }
        nc.addObserverForName(UIApplicationWillEnterForegroundNotification, null, main) { _ ->
            current?.let { s ->
                s.refreshToday(Clock.System.todayIn(TimeZone.currentSystemDefault()))
                IosSettings.pull(s)
            }
        }
        // Face ID penceresi kapanınca da "etkin" olunur: doğrulama yalnızca gerçekten arka plandan dönülünce istenir
        nc.addObserverForName(UIApplicationDidBecomeActiveNotification, null, main) { _ ->
            if (!wasInBackground) return@addObserverForName
            wasInBackground = false
            current?.let { s -> if (s.locked) s.unlockRequest++ }
        }
    }
}
