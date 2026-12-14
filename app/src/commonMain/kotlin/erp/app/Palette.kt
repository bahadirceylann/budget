package erp.app

import androidx.compose.foundation.background
import erp.core.text.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import erp.app.screens.newBillTemplate
import erp.app.ui.*
import erp.core.budget.*
import erp.core.text.TrText
import kotlinx.datetime.plus

/** Komut paletinde bir satır. */
class PaletteAction(
    val title: String,
    val subtitle: String? = null,
    val icon: ImageVector,
    val color: Color? = null,
    val keywords: String = "",
    /** Yazılan metinden türetilen (ör. "netflix 229") eylemler her zaman üstte gösterilir. */
    val fromQuery: Boolean = false,
    /** Seçilince paleti kapatmak yerine arama kutusuna bu metni yazar (hazır sorular için). */
    val fillQuery: String? = null,
    val run: () -> Unit,
)

private fun monthName(m: kotlinx.datetime.LocalDate) = m.monthLabel()

/** "geçen ay ne kadar harcadım?" gibi sorulara verilerden yanıt üretir. */
fun paletteAnswers(state: AppState, query: String): List<PaletteAction> {
    val q = TrText.fold(query)
    if (q.length < 3) return emptyList()
    val out = mutableListOf<PaletteAction>()
    // Aylık kategori toplamları yalnızca soru harcamayla ilgiliyse hesaplanır ("ayar" yazarken tüm yılları gruplamasın)
    val monthly by lazy { erp.core.analysis.Stats.monthly(state.statements.toList(), state.data.categoryRules, state.data.cash) }
    val thisMonth = BudgetPlanner.firstOfMonth(state.today)
    fun spendOf(m: kotlinx.datetime.LocalDate) = monthly.firstOrNull { it.first == m }?.second
    val lastMonth = thisMonth.plus(kotlinx.datetime.DatePeriod(months = -1))
    val asksSpend = "HARCA" in q || "NE KADAR" in q || "TOPLAM" in q || "SPEN" in q || "HOW MUCH" in q || "TOTAL" in q
    val cat = SpendCategory.entries.filter { it != SpendCategory.FINANCE }.firstOrNull { TrText.fold(it.label).split(' ', '-', '&').filter { w -> w.length >= 4 }.any { w -> w in q } }
    val target = when {
        "GECEN AY" in q || "ONCEKI AY" in q || "LAST MONTH" in q -> lastMonth
        "BU AY" in q || "THIS MONTH" in q -> thisMonth
        else -> monthly.lastOrNull()?.first ?: thisMonth
    }
    fun answer(title: String, sub: String, icon: ImageVector, screen: Screen) =
        PaletteAction(title, sub, icon, null, fromQuery = true) { state.screen = screen }

    if (cat != null) {
        val m = spendOf(target)?.get(cat) ?: erp.core.model.Money.ZERO
        out += answer(tr("${monthName(target)}: ${cat.label} için ${m.fmt()}", "${monthName(target)}: ${m.fmt()} on ${cat.label}"), tr("İstatistik sayfasında ayrıntısı", "Details on the Statistics page"), cat.icon, Screen.STATS)
    } else if (asksSpend && ("AY" in q || "HARCA" in q || "MONTH" in q || "SPEN" in q)) {
        val sum = spendOf(target)?.values?.let { erp.core.model.Money.sum(it) }
        out += answer(
            if (sum == null) tr("${monthName(target)} için harcama verisi yok", "No spending data for ${monthName(target)}") else tr("${monthName(target)} harcaması: ${sum.fmt()}", "${monthName(target)} spending: ${sum.fmt()}"),
            if (target == thisMonth && sum == null) tr("Bu ayın harcamaları henüz ekstreye yansımamış olabilir", "This month's spending may not be on a statement yet") else tr("Kart harcamaları, iadeler düşülmüş", "Card spending, minus refunds"),
            Ico.Chart, Screen.STATS,
        )
    }
    if ("FAIZ" in q || "INTEREST" in q) {
        val y = state.today.year
        out += answer(tr("$y yılında faiz + vergi: ${erp.core.analysis.Stats.creditCostInYear(state.statements.toList(), y).fmt()}", "Interest + tax in $y: ${erp.core.analysis.Stats.creditCostInYear(state.statements.toList(), y).fmt()}"), tr("Faiz analizi sayfasında ayrıntısı", "Details on the Interest page"), Ico.Percent, Screen.INTEREST)
    }
    if ("KALAN" in q || "HARCAYABIL" in q || "BUTCE" in q || "CAN I SPEND" in q || "LEFT" in q || "BUDGET" in q) {
        val p = state.monthPlan()
        out += answer(tr("Bu ay harcanabilir kalan: ${p.leftToSpend.fmt()}", "Left to spend this month: ${p.leftToSpend.fmt()}"), tr("Gelir ${p.income.fmt()} · sabit ${p.fixed.fmt()} · harcanan ${p.flexibleSpent.fmt()}", "Income ${p.income.fmt()} · fixed ${p.fixed.fmt()} · spent ${p.flexibleSpent.fmt()}"), Ico.Wallet, Screen.PLAN)
    }
    if ("NEREYE" in q || "EN COK" in q || "WHERE" in q || "MOST" in q) {
        // Ayın en çok harcanan işyeri; önceki aya göre azalmış olsa da
        val top = erp.core.analysis.Stats.topMerchants(state.statements.toList(), target, state.data.merchantAliases, limit = 1).firstOrNull()
        if (top != null) out += answer(tr("${monthName(target)} en çok: ${top.first} (${top.second.fmt()})", "${monthName(target)} top: ${top.first} (${top.second.fmt()})"), tr("İşlemler sayfasında ara", "Search on the Transactions page"), Ico.Wallet, Screen.TRANSACTIONS)
    }
    if (("ABONELIK" in q || "SUBSCRIPTION" in q) && asksSpend) {
        val monthlyTry = state.data.subscriptions.filter { it.active }.mapNotNull { state.toTry(it.monthlyAmount, it.currency) }.let { erp.core.model.Money.sum(it) }
        out += answer(tr("Abonelikler ayda ${monthlyTry.fmt()}, yılda ${(monthlyTry * 12).fmt()}", "Subscriptions: ${monthlyTry.fmt()} a month, ${(monthlyTry * 12).fmt()} a year"), tr("Abonelikler sayfası", "Subscriptions page"), Ico.Repeat, Screen.SUBSCRIPTIONS)
    }
    return out
}

private val QUESTIONS get() = listOf(tr("Geçen ay ne kadar harcadım?", "How much did I spend last month?"), tr("Bu ay ne kadar harcayabilirim?", "How much can I spend this month?"), tr("Bu yıl faize ne kadar ödedim?", "How much interest did I pay this year?"), tr("Geçen ay en çok nereye harcadım?", "Where did I spend the most last month?"))

/** Yazılan metne göre önerilecek eylemleri üretir. */
fun paletteActions(state: AppState, query: String, compact: Boolean = false): List<PaletteAction> {
    val q = query.trim()
    val d = state.data
    val out = mutableListOf<PaletteAction>()

    // 0) Yapay zekâ: yazılanı asistana gönderir ("dün 250 TL benzin aldım", "bu ay markete ne kadar harcadım?").
    // Asistan değişiklikleri yalnızca önerir; Asistan sayfasında onaylanınca kaydedilir.
    if (q.length >= 4 && state.ai?.hasKey == true) {
        out += PaletteAction(tr("Asistana sor: $q", "Ask the assistant: $q"), tr("Yapay zekâ verilerinizi okuyup yanıtlar ya da kayıt önerir", "AI reads your data and answers or proposes an entry"),
            Ico.Sparkle, Color(0xFF0091FF), fromQuery = true) {
            state.screen = Screen.ASSISTANT
            state.askAssistant(q, quick = QuickEntry.parse(q) != null || q.any(Char::isDigit))
        }
    }

    // 1) Serbest giriş: "ad tutar" → abonelik / fatura / hesaplaşma
    QuickEntry.parse(q)?.let { e ->
        val amountText = e.amount.fmtIn(e.currency)
        val billType = guessBillType(e.name)
        val person = d.people.firstOrNull { TrText.fold(it.name) == TrText.fold(e.name) }
        if (person != null && e.currency == Currency.TRY) {
            out += PaletteAction(tr("${person.name} bana $amountText ödedi", "${person.name} paid me $amountText"), tr("Hesaplaşmaya kaydedilir", "Saved to settle-up"), Ico.Exchange, Semantic.positive, fromQuery = true) {
                state.settle(person.id, theyPaid = true, amount = e.amount)
            }
            out += PaletteAction(tr("Ben ${erp.core.text.TrText.dative(person.name)} $amountText ödedim", "I paid ${person.name} $amountText"), tr("Hesaplaşmaya kaydedilir", "Saved to settle-up"), Ico.Exchange, Semantic.warning, fromQuery = true) {
                state.settle(person.id, theyPaid = false, amount = e.amount)
            }
        }
        val subAction = PaletteAction(
            tr("Abonelik ekle: ${e.name} · $amountText${(e.cycle ?: Cycle.MONTHLY).let { " / ${it.label.lowercase()}" }}", "Add subscription: ${e.name} · $amountText${(e.cycle ?: Cycle.MONTHLY).let { " / ${it.label.lowercase()}" }}"),
            tr("Yenileme bugünden başlar; sonradan satırda düzenleyebilirsiniz", "Renewal starts today; you can edit it in the row later"), Ico.Repeat, Color(0xFF6E56CF), fromQuery = true,
        ) {
            val s = Subscription(id = newId(), name = e.name, amount = e.amount, currency = e.currency,
                cycle = e.cycle ?: Cycle.MONTHLY, renewalAnchor = state.today)
            state.saveSubscription(s, tr("${e.name} aboneliği eklendi", "${e.name} subscription added"))
            state.screen = Screen.SUBSCRIPTIONS
        }
        val billAction = if (e.currency == Currency.TRY) PaletteAction(
            tr("Fatura ekle: ${e.name} · $amountText", "Add bill: ${e.name} · $amountText"),
            tr("${(billType ?: BillType.OTHER).label} · bu ay · ödenmedi", "${(billType ?: BillType.OTHER).label} · this month · unpaid"), (billType ?: BillType.OTHER).icon, (billType ?: BillType.OTHER).color, fromQuery = true,
        ) {
            val b = newBillTemplate(state).copy(title = e.name, type = billType ?: BillType.OTHER, amount = e.amount)
            state.saveBill(b, tr("${e.name} faturası eklendi", "${e.name} bill added"))
            state.screen = Screen.BILLS
        } else null
        // Fatura gibi görünen adlarda fatura önce gelsin
        if (billType != null) { billAction?.let(out::add); out += subAction } else { out += subAction; billAction?.let(out::add) }
    }
    // Satın alma hedefi: "koltuk 45000 haziran" gibi, sonda ay adı / "6 ay" olabilir
    GoalPlanner.parseQuick(q, state.today)?.takeIf { it.first.currency == Currency.TRY }?.let { (e, target) ->
        val cat = GoalPlanner.guessCategory(e.name)
        out += PaletteAction(tr("Satın alma hedefi: ${e.name} · ${e.amount.fmt()}", "Purchase goal: ${e.name} · ${e.amount.fmt()}") + (target?.let { " · ${it.monthLabel()}" } ?: ""),
            tr("Birikim planı Satın alma planı sayfasında", "Savings plan on the Purchase Plan page"), cat.icon, cat.color, keywords = tr("hedef plan birikim", "hedef plan birikim goal plan saving"), fromQuery = true) {
            state.saveGoal(PurchaseGoal(newId(), e.name, e.amount, cat, targetDate = target, createdAt = state.today), tr("${e.name} plana eklendi", "${e.name} added to the plan"))
            state.screen = Screen.GOALS
        }
    }

    // Sorular
    out += paletteAnswers(state, q)
    if (q.isBlank()) QUESTIONS.forEach { question ->
        out += PaletteAction(question, tr("Hazır soru", "Suggested question"), Ico.Sparkle, keywords = "soru", fillQuery = question) {}
    }

    // 3) Genel eylemler
    fun sc(key: String) = if (compact || key.isEmpty()) null else key
    if (state.pdfImport && state.fileImport) out += PaletteAction(tr("Ekstre yükle (PDF)", "Import statement (PDF)"), sc("⌘O"), Ico.Upload, keywords = tr("pdf import içe aktar kart", "pdf import içe aktar kart statement card")) { state.importStatements() }
    if (state.fileImport) out += PaletteAction(tr("CSV içe aktar", "Import CSV"), tr("Desteklenmeyen banka ya da hesap dökümü", "Unsupported bank or account export"), Ico.Table, keywords = tr("excel csv içe aktar banka hesap yapı kredi akbank ziraat", "excel csv içe aktar banka hesap yapı kredi akbank ziraat import bank account")) { state.importCsv() }
    if (state.fileExport) out += PaletteAction(tr("Abonelikleri dışa aktar (CSV)", "Export subscriptions (CSV)"), null, Ico.Download, keywords = tr("excel csv dışa aktar export", "excel csv dışa aktar export")) {
        state.saveTextFile("abonelikler-${state.today}.csv", erp.core.io.CsvExport.subscriptions(state.data.subscriptions, state.today))
    }
    if (state.fileExport) out += PaletteAction(tr("Faturaları dışa aktar (CSV)", "Export bills (CSV)"), null, Ico.Download, keywords = tr("excel csv dışa aktar export", "excel csv dışa aktar export")) {
        state.saveTextFile("faturalar-${state.today}.csv", erp.core.io.CsvExport.bills(state.data.bills, state.data))
    }
    out += PaletteAction(tr("Satın alma hedefi ekle…", "Add purchase goal…"), tr("Mobilya, bilgisayar, sağlık harcaması…", "Furniture, computer, health expense…"), Ico.Target, keywords = tr("hedef birikim plan alım mobilya bilgisayar", "hedef birikim plan alım mobilya bilgisayar goal saving purchase furniture computer")) { state.dialog = Dialog.GoalForm(null) }
    out += PaletteAction(tr("Gelir ekle…", "Add income…"), tr("Maaş, burs…", "Salary, scholarship…"), Ico.Coins, Semantic.positive, tr("maaş gelir bütçe", "maaş gelir bütçe salary income budget")) { state.dialog = Dialog.IncomeForm(null) }
    out += PaletteAction(if (state.hideAmounts) tr("Tutarları göster", "Show amounts") else tr("Tutarları gizle", "Hide amounts"), sc("⌘H"), if (state.hideAmounts) Ico.Eye else Ico.EyeOff, keywords = tr("gizlilik ekran paylaş göz", "gizlilik ekran paylaş göz privacy screen share eye hide")) { state.toggleAmounts() }
    if (state.lock != null) out += PaletteAction(if (state.lockEnabled) tr("Şimdi kilitle", "Lock now") else tr("Uygulama kilidini aç…", "Turn on app lock…"), tr("Touch ID / Mac parolası", "Touch ID / Mac password"), Ico.Lock, keywords = tr("kilit güvenlik touch id parola", "kilit güvenlik touch id parola lock security password")) {
        if (state.lockEnabled) state.locked = true else state.dialog = Dialog.LockSetup
    }
    if (state.backup != null) {
        out += PaletteAction(tr("Yedek al", "Back up"), tr("Şifreli yedek dosyası", "Encrypted backup file"), Ico.Shield, keywords = tr("yedekle backup kaydet dışa aktar icloud", "yedekle backup kaydet dışa aktar icloud save export")) { state.dialog = Dialog.Backup() }
        out += PaletteAction(tr("Yedekten geri yükle", "Restore from backup"), if (compact) tr("Şifreli .erpyedek dosyasından", "From an encrypted .erpyedek file") else tr("Yeni bilgisayara taşıma", "Moving to a new computer"), Ico.Undo, keywords = tr("restore geri getir taşı içe aktar erpyedek", "restore geri getir taşı içe aktar erpyedek import")) { state.dialog = Dialog.Backup(restorePath = "") }
    }
    out += PaletteAction(tr("Yeni abonelik…", "New subscription…"), tr("Formla ekle", "Add with a form"), Ico.Repeat, Color(0xFF6E56CF), tr("ekle servis üyelik", "ekle servis üyelik add service membership subscription")) { state.dialog = Dialog.SubscriptionForm(null) }
    out += PaletteAction(tr("Yeni fatura…", "New bill…"), tr("Formla ekle", "Add with a form"), Ico.Receipt, Color(0xFFF76B15), tr("ekle elektrik su doğalgaz internet kira aidat", "ekle elektrik su doğalgaz internet kira aidat add bill electricity water gas rent")) {
        state.dialog = Dialog.BillForm(newBillTemplate(state), true)
    }
    if (q.isNotBlank() && QuickEntry.parse(q) == null && q.length >= 2) {
        out += PaletteAction(tr("Kişi ekle: ${q.replaceFirstChar { it.uppercase() }}", "Add person: ${q.replaceFirstChar { it.uppercase() }}"), tr("Fatura paylaşımı için", "For splitting bills"), Ico.Person, Semantic.positive, fromQuery = true) {
            state.addPerson(q.replaceFirstChar { it.uppercase() })
        }
    } else {
        out += PaletteAction(tr("Kişi ekle…", "Add person…"), null, Ico.Person, keywords = tr("ev arkadaşı paylaş", "ev arkadaşı paylaş roommate share person")) { state.dialog = Dialog.AddPerson }
    }
    out += PaletteAction(tr("Temayı değiştir (şu an: ${state.theme.label})", "Change theme (now: ${state.theme.label})"), sc("⌘L"), Ico.Moon, keywords = tr("karanlık koyu açık tema görünüm", "karanlık koyu açık tema görünüm dark light theme appearance")) { state.cycleTheme() }

    // Sayfalar
    Screen.entries.forEach { s ->
        out += PaletteAction(tr("${s.title} sayfasına git", "Go to ${s.title}"), if (s.key.isEmpty()) null else sc("⌘${s.key}"), s.icon, keywords = tr("git sayfa ekran", "git sayfa ekran go page screen")) { state.screen = s }
    }

    // 4) Kayıtlı veriler üzerinde hızlı işlemler
    d.people.forEach { p ->
        out += PaletteAction(tr("Hesaplaş: ${p.name}", "Settle up: ${p.name}"), tr("Ödeme kaydet", "Record payment"), Ico.Exchange, Semantic.positive, tr("ödeme borç alacak", "ödeme borç alacak payment debt owed")) { state.dialog = Dialog.Settle(p.id) }
    }
    d.bills.filter { !it.isPaid }.forEach { b ->
        out += PaletteAction(tr("Ödendi işaretle: ${b.title}", "Mark paid: ${b.title}"), tr("${b.amount.fmt()} · son ödeme ${b.dueDate.short()}", "${b.amount.fmt()} · due ${b.dueDate.short()}"), Ico.Check, Semantic.positive, tr("fatura öde", "fatura öde pay bill")) {
            state.markBillPaid(b)
        }
    }
    d.subscriptions.forEach { s ->
        out += PaletteAction(tr("Düzenle: ${s.name}", "Edit: ${s.name}"), "${s.amount.fmtIn(s.currency)} · ${s.cycle.label}", Ico.Edit, s.category.color, tr("abonelik değiştir ad tutar", "abonelik değiştir ad tutar subscription edit name amount")) {
            state.dialog = Dialog.SubscriptionForm(s)
        }
        out += PaletteAction(if (s.active) "Duraklat: ${s.name}" else tr("Sürdür: ${s.name}", "Resume: ${s.name}"), null, if (s.active) Ico.Pause else Ico.Play, s.category.color, tr("abonelik iptal", "abonelik iptal subscription cancel")) {
            state.toggleSubscription(s)
        }
    }

    if (q.isBlank()) {
        // Son kullanılanlar en üstte
        val recent = state.recentActions.mapNotNull { t -> out.firstOrNull { it.title == t } }
            .map { PaletteAction(it.title, tr("Son kullanılan", "Recently used") + (it.subtitle?.let { s -> " · $s" } ?: ""), it.icon, it.color, it.keywords, false, it.fillQuery, it.run) }
        return (recent + out.filter { !it.fromQuery && recent.none { r -> r.title == it.title } }).take(14)
    }
    val words = TrText.fold(q).split(' ').filter { it.isNotBlank() }
    val (direct, rest) = out.partition { it.fromQuery }
    val matched = rest.filter { a -> val hay = TrText.fold(a.title + " " + a.keywords); words.all { it in hay } }
    return (direct + matched).take(12)
}

@Composable
fun CommandPalette(state: AppState, onClose: () -> Unit) {
    val compact = LocalCompact.current
    val queryField = androidx.compose.foundation.text.input.rememberTextFieldState()
    val query = queryField.text.toString()
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(query) { index = 0 }
    val actions = remember(query, state.data, state.theme, state.hideAmounts, compact, state.statementRevision, state.today, state.language) { paletteActions(state, query, compact) }
    // Liste kısalınca seçim sınırda tutulur; kompozisyon sırasında durum yazmadan (ek yeniden çizim turu açmasın)
    val current = index.coerceIn(0, (actions.size - 1).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    // Telefonda seçim vurgusu yalnızca yazınca ya da (iPad klavyesi gibi) ok tuşlarıyla gezinince görünür;
    // Enter görünmeyen bir satırı çalıştırmaz, önce vurguyu gösterir
    var keyNav by remember { mutableStateOf(false) }
    val showSelection = !compact || keyNav || query.isNotBlank()
    fun run(a: PaletteAction) {
        if (a.fillQuery != null) { queryField.edit { replace(0, length, a.fillQuery); selection = androidx.compose.ui.text.TextRange(length) }; index = 0; return }
        if (!a.fromQuery) state.rememberAction(a.title)
        onClose(); a.run()
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val boxMod = if (compact) Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 20.dp).imePadding() else Modifier.width(640.dp)
        Column(
            boxMod.shadow(24.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> { if (showSelection) index = (current + 1).coerceAtMost((actions.size - 1).coerceAtLeast(0)); keyNav = true; true }
                        Key.DirectionUp -> { if (showSelection) index = (current - 1).coerceAtLeast(0); keyNav = true; true }
                        Key.Enter, Key.NumPadEnter -> { if (showSelection) actions.getOrNull(current)?.let(::run) else keyNav = true; true }
                        Key.Escape -> { onClose(); true }
                        else -> false
                    }
                },
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 14.dp else 20.dp, vertical = if (compact) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ico.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(
                        if (compact) tr("Ara ya da yaz: \"spotify 59,99\", \"su 320\"", "Search or type: \"spotify 59.99\", \"water 320\"") else tr("Ne yapmak istersin? Ör. \"spotify 59,99\", \"su 320\", \"Ali 500\"", "What would you like to do? E.g. \"spotify 59.99\", \"water 320\", \"Ali 500\""),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (compact) 15.sp else 16.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    BasicTextField(
                        queryField, lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = if (compact) 15.sp else 16.sp),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (compact) IconAction(Ico.Close, tr("Kapat", "Close"), onClose, size = 30.dp)
                else Text("esc", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
            Column(Modifier.heightIn(max = if (compact) 360.dp else 460.dp).verticalScroll(rememberScrollState()).padding(8.dp)) {
                if (actions.isEmpty()) Hint(tr("Eşleşen bir şey yok. \"ad tutar\" yazarak hızlıca abonelik ya da fatura ekleyebilirsiniz.", "Nothing matches. Type \"name amount\" to quickly add a subscription or bill."), Modifier.padding(14.dp))
                actions.forEachIndexed { i, a ->
                    val selected = showSelection && i == current
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .pointerHoverIcon(PointerIcon.Hand).clickable { run(a) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(a.icon, a.color ?: MaterialTheme.colorScheme.primary, 34.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = if (a.fromQuery) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            a.subtitle?.takeIf { it.isNotEmpty() }?.let { Hint(it) }
                        }
                        if (selected) Icon(Ico.Next, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (!compact) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 20.dp, vertical = 10.dp)) {
                Hint(tr("↑↓ seç · ↵ uygula · ⌘1–0 sayfalar · ⌘O ekstre · ⌘H tutarları gizle · ⌘B yedek · ⌘L tema", "↑↓ select · ↵ run · ⌘1–0 pages · ⌘O statement · ⌘H hide amounts · ⌘B backup · ⌘L theme"))
            }
        }
    }
    LaunchedEffect(Unit) { if (!compact) focus.requestFocus() }
}
