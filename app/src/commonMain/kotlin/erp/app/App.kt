package erp.app

import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.screens.*
import erp.app.ui.*
import erp.core.text.tr
import kotlinx.coroutines.delay
import kotlinx.datetime.todayIn
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

/** Platform kabuğu, durum çubuğu simgelerini temaya uydurmak için verir (Android); öbürlerinde boş. */
val LocalSystemBars = androidx.compose.runtime.staticCompositionLocalOf<(dark: Boolean) -> Unit> { {} }

@Composable
fun App(state: AppState) {
    val dark = when (state.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val systemBars = LocalSystemBars.current
    androidx.compose.runtime.LaunchedEffect(dark) { systemBars(dark) }
    // Gece yarısını geçince ya da uygulama günler sonra öne gelince "bugün" ilerlesin (arka planda beklerken
    // döngü durur, öne gelince ilk turda günceller)
    androidx.compose.runtime.LaunchedEffect(state) {
        while (true) {
            state.refreshToday(kotlin.time.Clock.System.todayIn(kotlinx.datetime.TimeZone.currentSystemDefault()))
            delay(30_000)
        }
    }
    ErpTheme(dark) {
        Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); state.touch() } }
            }) {
            // Kilit, içeriği kompozisyondan çıkarmaz, en üstte tam ekran bir katman olarak çizilir: yazılmakta olan form
            // (açık pencere) kilitlenince silinmesin, kilit açılınca kaldığı yerden devam edilsin. Katman, sonradan
            // açıldığı için açık pencerelerin de üstündedir; içerik erişilebilirlik ağacından gizlenir.
            if (state.locked) LockOverlay(state)
            BoxWithConstraints(Modifier.fillMaxSize().then(if (state.locked) Modifier.clearAndSetSemantics {} else Modifier)) {
                // Telefon gibi dar ekranlarda kenar çubuğu açılır-kapanır bir çekmece olur
                val compact = maxWidth < 760.dp
                CompositionLocalProvider(LocalCompact provides compact) {
                    if (compact) CompactShell(state)
                    else Row(Modifier.fillMaxSize()) {
                        Sidebar(state, collapsed = state.sidebarCollapsed)
                        Column(Modifier.fillMaxSize()) {
                            TopBar(state)
                            BackSwipeBox(state, Modifier.fillMaxSize()) {
                                ScreenContent(state)
                                NoticeBar(state, Modifier.align(Alignment.BottomCenter).padding(24.dp))
                            }
                        }
                    }
                    DialogHost(state)
                }
            }
        }
    }
}

/** Sayfa başlığının altında duran, o sayfayla ilgili kısayol düğmesi. */
data class Shortcut(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val color: Color? = null, val action: () -> Unit)

/** Açık sayfanın kısayolları; [erp.app.screens.ScreenScaffold] başlığın altında gösterir. */
val LocalShortcuts = staticCompositionLocalOf<List<Shortcut>> { emptyList() }

/**
 * Her sayfada o sayfayla ilgili hızlı işlemler ve ilişkili sayfalar. Aynı düğme birden çok sayfada
 * bilerek tekrarlanır: işi o an bulunduğun yerden bitirebilmek için.
 */
fun screenShortcuts(state: AppState, s: Screen): List<Shortcut> {
    fun go(t: Screen) = Shortcut(t.icon, t.title) { state.screen = t }
    val upload = if (state.pdfImport && state.fileImport) Shortcut(Ico.Upload, tr("Ekstre yükle", "Import statement")) { state.importStatements() } else null
    val csv = if (state.fileImport) Shortcut(Ico.Table, tr("CSV içe aktar", "Import CSV")) { state.importCsv() } else null
    val bill = Shortcut(Ico.Receipt, tr("Fatura ekle", "Add bill"), BillColor) { state.dialog = Dialog.BillForm(newBillTemplate(state), true) }
    val sub = Shortcut(Ico.Repeat, tr("Abonelik ekle", "Add subscription"), SubscriptionCategoryColor) { state.dialog = Dialog.SubscriptionForm(null) }
    val goal = Shortcut(Ico.Target, tr("Hedef ekle", "Add goal")) { state.dialog = Dialog.GoalForm(null) }
    val income = Shortcut(Ico.Coins, tr("Gelir ekle", "Add income"), Semantic.positive) { state.dialog = Dialog.IncomeForm(null) }
    val settle = Shortcut(Ico.Exchange, tr("Hesaplaş", "Settle up"), Semantic.positive) { state.dialog = Dialog.Settle(null) }
    val shot = state.importScreenshots?.let { Shortcut(Ico.Image, tr("Ekran görüntüsü", "Screenshot")) { it() } }
    val restore = if (state.backup != null) Shortcut(Ico.Shield, tr("Yedekten yükle", "Restore backup")) { state.dialog = Dialog.Backup(restorePath = "") } else null
    return when (s) {
        // Genel bakışta kısayol yok: aynı işler sayfadaki "Hızlı işlemler" alanında
        Screen.OVERVIEW, Screen.ASSISTANT -> emptyList()
        Screen.ASSETS -> listOf(go(Screen.GOALS), go(Screen.PLAN), go(Screen.OVERVIEW))
        Screen.SHOPPING -> listOf(Shortcut(Ico.Coins, tr("Nakit", "Cash")) { state.assetsPage = AssetsPage.CASH; state.screen = Screen.ASSETS }, go(Screen.PLAN))
        Screen.TRANSACTIONS -> listOfNotNull(shot, upload, if (state.pdfImport) csv else null, go(Screen.STATS), go(Screen.PLAN))
        Screen.INTEREST -> listOf(go(Screen.INSTALLMENTS), go(Screen.STATEMENTS), go(Screen.OVERVIEW))
        Screen.INSTALLMENTS -> listOf(go(Screen.INTEREST), go(Screen.CALENDAR), go(Screen.GOALS))
        Screen.STATEMENTS -> listOfNotNull(shot, if (state.pdfImport) csv else null, if (state.pdfImport) restore else null, go(Screen.TRANSACTIONS), go(Screen.INTEREST))
        Screen.PLAN -> listOf(goal, sub, bill, go(Screen.STATS))
        Screen.GOALS -> listOf(income, go(Screen.INSTALLMENTS), go(Screen.CALENDAR))
        Screen.CALENDAR -> listOf(bill, sub, goal, go(Screen.PLAN))
        Screen.SETTINGS -> emptyList()
        Screen.STATS -> listOf(go(Screen.TRANSACTIONS), go(Screen.PLAN), go(Screen.SUBSCRIPTIONS))
        Screen.SUBSCRIPTIONS -> listOf(go(Screen.CALENDAR), go(Screen.PLAN), bill)
        Screen.BILLS -> listOf(settle, sub, go(Screen.CALENDAR), go(Screen.PLAN))
    }
}

/** ⌘N: açık sayfaya göre "yeni" kaydı açar; sayfanın yeni kaydı yoksa arama / hızlı ekleme. */
fun newForScreen(state: AppState) {
    state.dialog = when (state.screen) {
        Screen.BILLS -> Dialog.BillForm(newBillTemplate(state), true)
        Screen.SUBSCRIPTIONS -> Dialog.SubscriptionForm(null)
        Screen.GOALS -> Dialog.GoalForm(null)
        Screen.PLAN -> Dialog.IncomeForm(null)
        Screen.ASSETS -> when (state.assetsPage) {
            AssetsPage.ACCOUNTS -> Dialog.AccountForm(null)
            AssetsPage.INVESTMENTS -> Dialog.HoldingForm(null)
            AssetsPage.CASH -> Dialog.CashForm(erp.core.budget.CashKind.SPEND)
            AssetsPage.SALES -> Dialog.SaleForm(null)
        }
        Screen.OVERVIEW, Screen.STATEMENTS, Screen.TRANSACTIONS -> { state.importStatements(); return }
        else -> Dialog.Palette
    }
}

/** Açık sayfanın içeriği; geniş ve dar düzen aynı içeriği kullanır. */
@Composable
private fun ScreenContent(state: AppState) {
    AnimatedContent(
        targetState = state.screen,
        transitionSpec = {
            (fadeIn(tween(220, 60)) + slideInVertically(tween(260)) { it / 30 }) togetherWith fadeOut(tween(90))
        },
        label = "screen",
    ) { screen ->
        CompositionLocalProvider(LocalShortcuts provides remember(screen, state.backup, state.language) { screenShortcuts(state, screen) }) {
            if (state.statements.isEmpty() && screen.needsStatements) EmptyState(state)
            else when (screen) {
                Screen.OVERVIEW -> OverviewScreen(state)
                Screen.ASSISTANT -> AssistantScreen(state)
                Screen.ASSETS -> AssetsScreen(state)
                Screen.SHOPPING -> ShoppingScreen(state)
                Screen.TRANSACTIONS -> TransactionsScreen(state)
                Screen.INTEREST -> InterestScreen(state)
                Screen.INSTALLMENTS -> InstallmentsScreen(state)
                Screen.STATEMENTS -> StatementsScreen(state)
                Screen.PLAN -> PlanScreen(state)
                Screen.GOALS -> GoalsScreen(state)
                Screen.CALENDAR -> CalendarScreen(state)
                Screen.STATS -> StatsScreen(state)
                Screen.SUBSCRIPTIONS -> SubscriptionsScreen(state)
                Screen.BILLS -> BillsScreen(state)
                Screen.SETTINGS -> SettingsScreen(state)
            }
        }
    }
}

/**
 * Sol kenardan sağa kaydırınca genel bakışa döner (iOS'taki geri hareketi gibi); genel bakıştayken çalışmaz.
 * Yalnızca dokunmatik / kalemle çalışır; kaydırma sürerken kenarda bir geri oku belirir.
 */
@Composable
private fun BackSwipeBox(state: AppState, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    var progress by remember { mutableStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = with(density) { 30.dp.toPx() }
    val threshold = with(density) { 90.dp.toPx() }
    Box(modifier.pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse || down.position.x > edge || !state.canGoBack) return@awaitEachGesture
            var dx = 0f
            var dy = 0f
            var dragging = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                dx += ch.position.x - ch.previousPosition.x
                dy += ch.position.y - ch.previousPosition.y
                if (!dragging) {
                    val slop = viewConfiguration.touchSlop
                    if (kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) break
                    if (dx > slop && dx > kotlin.math.abs(dy)) dragging = true
                }
                if (dragging) { ch.consume(); progress = (dx / threshold).coerceIn(0f, 1.25f) }
            }
            if (dragging && dx >= threshold) state.back()
            progress = 0f
        }
    }) {
        content()
        if (progress > 0f) {
            val ready = progress >= 1f
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = (-44 + 60 * progress.coerceAtMost(1f)).dp)
                    .size(44.dp).clip(CircleShape)
                    .background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.75f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Ico.ChevronLeft, tr("Geri", "Back"), Modifier.size(22.dp), tint = Color.White) }
        }
    }
}

/** Geri düğmesi: önceki sayfa varsa görünür; ipucunda nereye dönüleceği yazar. */
@Composable
private fun BackButton(state: AppState, size: androidx.compose.ui.unit.Dp = 34.dp) {
    val prev = state.previousScreen
    val compact = LocalCompact.current
    AnimatedVisibility(prev != null, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
        IconAction(Ico.ChevronLeft, tr("Geri", "Back") + ": ${prev?.title ?: ""}" + if (compact) "" else " (⌘[)", { state.back() }, tint = MaterialTheme.colorScheme.primary, size = size)
    }
}

/** Telefon düzeni: üstte çekmece ve geri düğmeleri ile başlık, soldan açılan kenar çubuğu. */
@Composable
private fun CompactShell(state: AppState) {
    var drawer by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            // Üst çubuk: çekmece düğmesi, hemen yanında sayfanın simgesi ve başlığı, sağda araçlar.
            // Telefonda geri dönmek için sol kenardan sağa kaydırılır; fare kaydıramadığı için dar masaüstü penceresinde geri düğmesi var.
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!state.touchScreen && state.previousScreen != null)
                    IconAction(Ico.ChevronLeft, tr("Geri", "Back"), { state.back() }, tint = MaterialTheme.colorScheme.onSurface, size = 42.dp)
                IconAction(Ico.Menu, tr("Sekmeler", "Tabs"), { drawer = true }, tint = MaterialTheme.colorScheme.onSurface, size = 42.dp)
                val pageTitle = if (state.screen == Screen.SETTINGS) state.settingsPage.title else state.screen.title
                AnimatedContent(state.screen to pageTitle, Modifier.weight(1f).padding(start = 2.dp),
                    transitionSpec = { (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 10 }) togetherWith fadeOut(tween(120)) }, label = "title") { (s, title) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(s.icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                        Spacer(Modifier.width(10.dp))
                        Text(title, fontSize = if (title.length > 13) 20.sp else 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                IconAction(Ico.Search, tr("Ara ya da hızlı ekle", "Search or quick add"), { state.dialog = Dialog.Palette }, size = 40.dp)
                IconAction(if (state.hideAmounts) Ico.EyeOff else Ico.Eye, if (state.hideAmounts) tr("Tutarları göster", "Show amounts") else tr("Tutarları gizle", "Hide amounts"), state::toggleAmounts, size = 40.dp)
                NotificationBell(state, size = 40.dp)
            }
            BackSwipeBox(state, Modifier.weight(1f).fillMaxWidth()) {
                ScreenContent(state)
                NoticeBar(state, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).imePadding().padding(12.dp))
            }
        }
        // Çekmece: karartılmış zemine dokununca ya da sola kaydırınca kapanır
        AnimatedVisibility(drawer, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)).clickable(remember { MutableInteractionSource() }, null) { drawer = false })
        }
        AnimatedVisibility(
            drawer,
            enter = slideInHorizontally(tween(240)) { -it },
            exit = slideOutHorizontally(tween(200)) { -it },
        ) {
            var dragged by remember { mutableStateOf(0f) }
            Box(
                Modifier.fillMaxHeight().width(284.dp).offset(x = with(androidx.compose.ui.platform.LocalDensity.current) { dragged.coerceAtMost(0f).toDp() })
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = { if (dragged < -60.dp.toPx()) drawer = false; dragged = 0f },
                            onDragCancel = { dragged = 0f },
                        ) { _, d -> dragged += d }
                    },
            ) {
                Sidebar(state, collapsed = false, onNavigate = { drawer = false },
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)))
            }
        }
    }
}

/** Ayarların alt sayfasının başlığı (ana sayfada "Ayarlar"). */
val SettingsPage.title get() = when (this) {
    SettingsPage.MAIN -> Screen.SETTINGS.title
    SettingsPage.DATA -> tr("Veriler", "Data")
    SettingsPage.NOTIFICATIONS -> tr("Bildirim Ayarları", "Notification Settings")
    SettingsPage.ABOUT -> tr("Hakkında", "About")
}

/** Uygulama genelindeki klavye kısayolları. Olay işlendiyse true döner. */
fun handleShortcut(state: AppState, e: KeyEvent): Boolean {
    // Kilitliyken hiçbir kısayol çalışmaz (dosya yükleme, yedek, gezinme, tutar gizleme…); olay kilit ekranına gider
    if (state.locked) return false
    // Bildirim paneli bir Dialog değil (ham katman): Esc'yi kendisi yakalayamaz
    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && state.dialog == Dialog.Notifications) { state.dialog = null; return true }
    if (e.type != KeyEventType.KeyDown || !(e.isMetaPressed || e.isCtrlPressed)) return false
    val digits = mapOf(Key.One to "1", Key.Two to "2", Key.Three to "3", Key.Four to "4", Key.Five to "5",
        Key.Six to "6", Key.Seven to "7", Key.Eight to "8", Key.Nine to "9", Key.Zero to "0")
    when (e.key) {
        Key.K -> state.dialog = Dialog.Palette
        Key.N -> newForScreen(state)
        Key.LeftBracket -> state.back()
        Key.O -> state.importStatements()
        Key.L -> state.cycleTheme()
        Key.Comma -> state.screen = Screen.SETTINGS
        Key.H -> state.toggleAmounts()
        Key.B -> state.dialog = Dialog.Backup()
        Key.Backslash -> state.toggleSidebar()
        in digits -> state.screen = Screen.entries.first { it.key == digits[e.key] }
        else -> return false
    }
    return true
}

@Composable
private fun DialogHost(state: AppState) {
    when (val d = state.dialog) {
        null -> {}
        is Dialog.SubscriptionForm -> SubscriptionDialog(state, d.existing) { state.dialog = null }
        is Dialog.BillForm -> BillDialog(state, d.bill, d.isNew) { state.dialog = null }
        Dialog.AddPerson -> PersonDialog(state) { state.dialog = null }
        is Dialog.Confirm -> FormDialog(d.title, { state.dialog = null }, onConfirm = { state.dialog = null; d.action() }, confirmEnabled = true,
            confirmText = d.confirmText, icon = Ico.Alert) { Text(d.message) }
        is Dialog.Settle -> SettlementDialog(state, d.personId) { state.dialog = null }
        Dialog.Palette -> CommandPalette(state) { state.dialog = null }
        is Dialog.Backup -> key(d) { BackupDialog(state, d.restorePath) { state.dialog = null } }
        is Dialog.IncomeForm -> IncomeDialog(state, d.existing) { state.dialog = null }
        is Dialog.ScreenshotImport -> ScreenshotImportDialog(state, d.results, d.fromFile) { state.dialog = null }
        is Dialog.CsvImport ->
            if (erp.core.io.CsvSubscriptionImport.looksLike(d.text)) SubscriptionImportDialog(state, d.text) { state.dialog = null }
            else CsvImportDialog(state, d.fileName, d.text, d.note) { state.dialog = null }
        is Dialog.CardPay -> CardPayDialog(state, d.statementId) { state.dialog = null }
        Dialog.LockSetup -> LockSetupDialog(state) { state.dialog = null }
        Dialog.DeleteData -> DeleteDataDialog(state) { state.dialog = null }
        is Dialog.AccountForm -> AccountFormDialog(state, d.existing) { state.dialog = null }
        Dialog.Balances -> BalancesDialog(state) { state.dialog = null }
        is Dialog.HoldingForm -> HoldingFormDialog(state, d.existing) { state.dialog = null }
        is Dialog.CashForm -> CashFormDialog(state, d.kind) { state.dialog = null }
        is Dialog.SaleForm -> SaleFormDialog(state, d.existing) { state.dialog = null }
        is Dialog.SaleSold -> SaleSoldDialog(state, d.itemId) { state.dialog = null }
        is Dialog.GoalForm -> GoalDialog(state, d.existing, d.preset) { state.dialog = null }
        Dialog.Notifications -> NotificationsPanel(state) { state.dialog = null }
        is Dialog.AiStatement -> key(d) { AiStatementDialog(state, d.fileName, d.reading) { state.dialog = null } }
        is Dialog.Receipts -> key(d) { ReceiptsDialog(state, d.items) { state.dialog = null } }
    }
    // Sırada bekleyen pencere (ör. birden çok dosyadan gelen önizlemeler): açık olan kapanınca gelir
    LaunchedEffect(state.dialog) { if (state.dialog == null) state.pendingDialogs.removeFirstOrNull()?.let { state.dialog = it } }
}

// ---------------------------------------------------------------- Kenar çubuğu

/**
 * Sol kenar çubuğu. Masaüstünde daraltılınca yalnızca simgeler kalır; telefonda çekmecenin içinde tam hâliyle durur.
 * [onNavigate] sayfa seçilince çağrılır (telefonda çekmeceyi kapatmak için).
 */
@Composable
private fun Sidebar(state: AppState, collapsed: Boolean, onNavigate: () -> Unit = {}, modifier: Modifier = Modifier) {
    val compact = LocalCompact.current
    val unpaidBills = state.data.bills.count { !it.isPaid }
    val overBudget = remember(state.language, state.data, state.statementRevision) { if (state.data.budgets.isEmpty()) 0 else state.monthPlan().overLimit.size }
    val width by animateDpAsState(if (collapsed) 76.dp else if (compact) 284.dp else 236.dp, tween(220))
    Column(
        Modifier.width(width).fillMaxHeight().background(MaterialTheme.colorScheme.surface).then(modifier)
            .padding(horizontal = if (collapsed) 10.dp else 16.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = if (collapsed) 0.dp else 6.dp, top = 6.dp, bottom = if (collapsed) 14.dp else 22.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!collapsed) {
                Logo(Modifier.size(36.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Budget", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(tr("bütçe & kart takibi", "budget & card tracking"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Masaüstünde kenarı daralt / genişlet; telefonda çekmeceyi kapat
            IconAction(
                if (collapsed) Ico.Menu else Ico.ChevronLeft,
                when { compact -> tr("Kapat", "Close"); collapsed -> tr("Kenar çubuğunu genişlet (⌘\\)", "Expand sidebar (⌘\\)"); else -> tr("Kenar çubuğunu daralt (⌘\\)", "Collapse sidebar (⌘\\)") },
                { if (compact) onNavigate() else state.toggleSidebar() },
                size = if (collapsed) 56.dp else 34.dp,
            )
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (!collapsed) SidebarHeader(tr("KREDİ KARTLARI", "CREDIT CARDS"))
            Screen.entries.filter { it != Screen.SETTINGS }.forEach { s ->
                if (s == Screen.PLAN) {
                    Spacer(Modifier.height(if (collapsed) 8.dp else 14.dp))
                    if (collapsed) HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    else SidebarHeader(tr("BÜTÇE", "BUDGET"))
                }
                val badge = when (s) {
                    Screen.PLAN -> overBudget.takeIf { it > 0 }?.let { it.toString() to Semantic.danger }
                    Screen.GOALS -> state.data.goals.count { it.isOpen && it.targetDate != null && it.targetDate!! < state.today && !it.remaining.isZero && !it.usesInstallments }
                        .takeIf { it > 0 }?.let { it.toString() to Semantic.warning }
                    Screen.BILLS -> unpaidBills.takeIf { it > 0 }?.let { it.toString() to Semantic.warning }
                    else -> null
                }
                NavItem(s, selected = state.screen == s, shortcut = if (s.key.isEmpty() || compact) "" else "⌘${s.key}", badge = badge, collapsed = collapsed) {
                    state.screen = s; onNavigate()
                }
            }
        }
        // Yedek, dosya yükleme ve diğer veri işlemleri Ayarlar › Veriler'de; yedek uyarısı yalnızca orada (Veriler satırında)
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(Modifier.padding(horizontal = if (collapsed) 12.dp else 0.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(6.dp))
        NavItem(Screen.SETTINGS, selected = state.screen == Screen.SETTINGS, shortcut = if (compact) "" else "⌘,",
            badge = null, collapsed = collapsed) {
            state.openSettings(); onNavigate()
        }
    }
}

@Composable
private fun SidebarHeader(text: String) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, bottom = 8.dp), letterSpacing = 1.sp)

@Composable
private fun NavItem(s: Screen, selected: Boolean, shortcut: String, badge: Pair<String, Color>?, collapsed: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.primaryContainer
            hovered -> MaterialTheme.colorScheme.surfaceVariant
            else -> Color.Transparent
        }, tween(160),
    )
    val fg by animateColorAsState(if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface, tween(160))
    val indicator by animateDpAsState(if (selected) 18.dp else 0.dp, tween(220))
    if (collapsed) {
        Box(
            Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(bg)
                .hoverable(source).pointerHoverIcon(PointerIcon.Hand).clickable(source, null, onClick = onClick).padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(s.icon, s.title, Modifier.size(22.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(end = 12.dp).size(9.dp).clip(CircleShape).background(badge.second))
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(bg)
            .hoverable(source).pointerHoverIcon(PointerIcon.Hand).clickable(source, null, onClick = onClick)
            .padding(start = 0.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(indicator).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(8.dp))
        Icon(s.icon, null, Modifier.size(20.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(s.title, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (badge != null) {
            Text(badge.first, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(badge.second).padding(horizontal = 7.dp, vertical = 2.dp))
        } else if (hovered) {
            Text(shortcut, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- Üst çubuk

/** Her sayfanın üstünde duran arama + hızlı işlem çubuğu: sayfadan ayrılmadan her şeye ulaşılır. */
@Composable
private fun TopBar(state: AppState) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(state)
        Spacer(Modifier.width(8.dp))
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        Box(Modifier.weight(1f)) { Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, if (hovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                .hoverable(source).pointerHoverIcon(PointerIcon.Text)
                .clickable(source, null) { state.dialog = Dialog.Palette }
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ico.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(tr("Ara ya da yaz: \"netflix 229,99\", \"elektrik 850\"…", "Search or type: \"netflix 229.99\", \"electricity 850\"…"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f), maxLines = 1)
            Text("⌘K", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 2.dp))
        } }
        Spacer(Modifier.width(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip(Ico.Repeat, tr("Abonelik", "Subscription"), { state.dialog = Dialog.SubscriptionForm(null) }, SubscriptionCategoryColor)
            ActionChip(Ico.Receipt, tr("Fatura", "Bill"), { state.dialog = Dialog.BillForm(newBillTemplate(state), true) }, BillColor)
            ActionChip(Ico.Exchange, tr("Hesaplaş", "Settle up"), { state.dialog = Dialog.Settle(null) }, Semantic.positive)
            if (state.lock != null) IconAction(Ico.Lock,
                if (state.lockEnabled) tr("Şimdi kilitle · uygulama kilidi açık", "Lock now · app lock is on") else state.lock.method.let { m -> tr("Uygulama kilidini aç ($m)", "Turn on app lock ($m)") },
                { if (state.lockEnabled) state.locked = true else state.dialog = Dialog.LockSetup },
                tint = if (state.lockEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            IconAction(if (state.hideAmounts) Ico.EyeOff else Ico.Eye, if (state.hideAmounts) tr("Tutarları göster (⌘H)", "Show amounts (⌘H)") else tr("Tutarları gizle (⌘H)", "Hide amounts (⌘H)"), state::toggleAmounts)
            NotificationBell(state, size = 34.dp)
        }
    }
}

private val SubscriptionCategoryColor = Color(0xFF6E56CF)
private val BillColor = Color(0xFFF76B15)

// ---------------------------------------------------------------- Bildirim

@Composable
private fun NoticeBar(state: AppState, modifier: Modifier) {
    val notice = state.notice
    LaunchedEffect(notice?.serial) {
        if (notice != null) { delay(if (notice.action != null) 6000 else 3500); if (state.notice?.serial == notice.serial) state.notice = null }
    }
    AnimatedVisibility(
        notice != null, modifier,
        enter = slideInVertically(tween(260)) { it } + fadeIn(),
        exit = slideOutVertically(tween(200)) { it } + fadeOut(),
    ) {
        val n = notice ?: return@AnimatedVisibility
        val compact = LocalCompact.current
        val widthMod = if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(min = 360.dp, max = 720.dp)
        Row(
            widthMod.clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.inverseSurface).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (n.action != null) Ico.Check else Ico.Sparkle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.inversePrimary)
            Spacer(Modifier.width(10.dp))
            Text(n.text, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.weight(1f, fill = false).padding(vertical = 6.dp))
            Spacer(Modifier.width(12.dp))
            if (n.action != null) TextButton(onClick = { state.notice = null; n.action.invoke() }) {
                Icon(Ico.Undo, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.inversePrimary)
                Spacer(Modifier.width(6.dp))
                Text(n.actionLabel ?: tr("Tamam", "OK"), color = MaterialTheme.colorScheme.inversePrimary)
            }
            IconAction(Ico.Close, tr("Kapat", "Close"), { state.notice = null }, MaterialTheme.colorScheme.inverseOnSurface, 30.dp)
        }
    }
}

// ---------------------------------------------------------------- Boş durum

@Composable
private fun EmptyState(state: AppState) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        StatementIllustration(Modifier.size(220.dp))
        Spacer(Modifier.height(12.dp))
        Text(tr("Henüz ekstre yok", "No statements yet"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            if (!state.fileImport) tr("Bu cihazda dosya içe aktarma henüz yok. Abonelik, fatura, hedef ve nakit kayıtlarınızı elle ekleyebilirsiniz.", "File import isn't available on this device yet. You can still add subscriptions, bills, goals and cash by hand.")
            else if (!state.pdfImport) tr("Bilgisayardaki verilerinizi .erpyedek yedek dosyasıyla getirin ya da CSV içe aktarın.", "Bring your data from the computer with an .erpyedek backup file, or import a CSV.")
            else tr("Garanti BBVA, İş Bankası veya Enpara kredi kartı ekstrenizin PDF'ini yükleyin ya da bir .erpyedek yedeğinden geri yükleyin.", "Import the PDF of your Garanti BBVA, İş Bankası or Enpara credit card statement, or restore from an .erpyedek backup."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(20.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.backup != null) ActionChip(Ico.Shield, tr("Yedekten geri yükle", "Restore from backup"), { state.dialog = Dialog.Backup(restorePath = "") }, filled = true)
            if (state.pdfImport && state.fileImport) ActionChip(Ico.Upload, if (LocalCompact.current) tr("Ekstre yükle", "Import statement") else tr("Ekstre yükle  ⌘O", "Import statement  ⌘O"), state.importStatements, filled = state.backup == null)
            if (state.fileImport) ActionChip(Ico.Table, tr("CSV içe aktar", "Import CSV"), { state.importCsv() })
        }
    }
}

/** Kilit ekranı, açık pencerelerin de üstünde duran tam ekran bir katmanda; geri / dışarı tıklama ile kapanmaz. */
@Composable
private fun LockOverlay(state: AppState) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // Kilitlenince arkadaki metin alanının odağı bırakılır: klavye girdisi gizli forma gitmesin
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.clearFocus(force = true) }
    // Kilitliyken açılan bir pencere (ör. Dosyalar'dan gelen CSV) kilidin üstüne çıkmasın: pencere değişince katman
    // yeniden oluşturulup en üste alınır
    androidx.compose.runtime.key(state.dialog) { androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false,
        ),
    ) { LockScreen(state) } }
}
