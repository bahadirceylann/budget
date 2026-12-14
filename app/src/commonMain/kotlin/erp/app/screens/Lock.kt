package erp.app.screens

import androidx.compose.foundation.layout.*
import erp.core.text.tr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppState
import erp.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Kilit ekranı: tutarlar ve veriler görünmez; platformun doğrulamasıyla (Touch ID, Face ID, parola) açılır. */
@Composable
fun LockScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun unlock() {
        val lock = state.lock ?: run { state.locked = false; return }
        busy = true; failed = false
        scope.launch {
            val ok = withContext(erp.app.BlockingDispatcher) { lock.authenticate(tr("Budget kilidini açın", "Unlock Budget")) }
            busy = false
            if (ok) { state.locked = false; state.touch() } else failed = true
        }
    }
    // Masaüstünde kilit ekranı görünür görünmez sorulur; telefonda uygulama gerçekten öne geldiğinde (unlockRequest)
    LaunchedEffect(state.unlockRequest) { if (!busy && (state.unlockRequest > 0 || !state.touchScreen)) unlock() }
    val t = rememberLoop(16000)
    Box(Modifier.fillMaxSize().heroBackground(HeroGradient) { t.value }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Logo(Modifier.size(84.dp))
            Spacer(Modifier.height(18.dp))
            Text(tr("Budget kilitli", "Budget is locked"), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(if (failed) tr("Doğrulanamadı. Tekrar deneyin.", "Could not verify. Try again.") else (state.lock?.method ?: "").let { m -> tr("$m ile açın.", "Unlock with $m.") }, color = Color.White.copy(alpha = 0.8f))
            Spacer(Modifier.height(22.dp))
            Button(::unlock, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF1C3FAA))) {
                Icon(Ico.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (busy) tr("Bekleniyor…", "Waiting…") else tr("Kilidi aç", "Unlock"))
            }
        }
    }
}

@Composable
fun LockSetupDialog(state: AppState, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    FormDialog(
        tr("Uygulama kilidi", "App lock"), onClose,
        onConfirm = {
            val lock = state.lock ?: return@FormDialog
            busy = true; status = tr("Hazırlanıyor… (ilk seferde birkaç saniye sürebilir)", "Preparing… (may take a few seconds the first time)")
            scope.launch {
                val ok = withContext(erp.app.BlockingDispatcher) { lock.available() && lock.authenticate(tr("Uygulama kilidini açmak için doğrulayın", "Verify to turn on app lock")) }
                busy = false
                if (ok) { state.setLockEnabledValue(true); onClose() }
                else status = if (withContext(erp.app.BlockingDispatcher) { lock.available() }) tr("Doğrulama yapılmadı.", "Not verified.") else
                    lock.unavailableHint
            }
        },
        confirmEnabled = !busy, confirmText = if (state.lockEnabled) tr("Yeniden doğrula", "Verify again") else tr("Kilidi etkinleştir", "Turn on lock"), icon = Ico.Lock,
    ) {
        state.lock?.let { l -> Text(tr("Uygulama ${l.whenAsked} ${l.method} istenir.", "${l.method} is asked ${l.whenAsked}.")) }
        Hint(if (state.touchScreen) tr("Tutarlar ve işlemler kilit ekranında görünmez. Veriler zaten şifreli; kilit, açık telefonda başkasının bakmasını engeller.", "Amounts and transactions are hidden on the lock screen. The data is already encrypted; the lock stops others looking on an unlocked phone.")
            else tr("Tutarlar ve işlemler kilit ekranında görünmez. Veritabanı zaten şifreli; kilit, açık bilgisayarda başkasının bakmasını engeller.", "Amounts and transactions are hidden on the lock screen. The database is already encrypted; the lock stops others looking on an unlocked computer."))
        if (state.lockEnabled) TextButton({ state.setLockEnabledValue(false); onClose() }) { Text(tr("Kilidi kapat", "Turn off lock"), color = Semantic.danger) }
        status?.let { Text(it, color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else Semantic.danger) }
    }
}
