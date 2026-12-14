package erp.app

import erp.core.text.Language
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIApplicationWillEnterForegroundNotification

/**
 * iPhone Ayarlar › Budget sayfası (iosApp/iosApp/Settings.bundle) ile uygulama içindeki ayarları eşler.
 * Ayarlar uygulamasında yapılan değişiklik, uygulama öne geldiğinde uygulanır; uygulamada yapılan değişiklik oraya yazılır.
 */
object IosSettings {
    private const val LANGUAGE = "language"
    private const val THEME = "theme"
    private const val HIDE = "hide_amounts"
    private const val VERSION = "version"

    private val defaults get() = NSUserDefaults.standardUserDefaults
    private var observing = false

    /** Ayarlar uygulamasındaki değerleri uygulamaya alır (yalnızca orada bir değer varsa). */
    fun pull(state: AppState) {
        defaults.stringForKey(LANGUAGE)?.let { code ->
            Language.entries.firstOrNull { it.code == code }?.let(state::setLanguageValue)
        }
        defaults.stringForKey(THEME)?.let { name ->
            ThemeMode.entries.firstOrNull { it.name == name }?.let { state.setThemeMode(it, announce = false) }
        }
        if (defaults.objectForKey(HIDE) != null) {
            val hide = defaults.boolForKey(HIDE)
            if (hide != state.hideAmounts) state.hideAmounts = hide
        }
    }

    /** Uygulamadaki güncel değerleri Ayarlar uygulamasına yazar. */
    fun push(state: AppState) {
        defaults.setObject(state.language.code, LANGUAGE)
        defaults.setObject(state.theme.name, THEME)
        defaults.setBool(state.hideAmounts, HIDE)
        defaults.setObject("$APP_VERSION ($APP_BUILD)", VERSION)
    }

    /** Uygulama her öne geldiğinde Ayarlar'daki değişiklikleri uygular. */
    fun observe(state: AppState) {
        if (observing) return
        observing = true
        NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            current?.let(::pull)
        }
    }
}
