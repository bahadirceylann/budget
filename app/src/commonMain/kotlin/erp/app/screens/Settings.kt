package erp.app.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.*
import erp.app.ui.*
import erp.core.budget.cardKey
import erp.core.model.Bank
import erp.core.text.Language
import erp.core.text.tr


/** Ayarlar: ana sayfa ve alt sayfaları (Veriler, Bildirim ayarları, Hakkında). */
@Composable
fun SettingsScreen(state: AppState) {
    val compact = LocalCompact.current
    val page = state.settingsPage
    // Telefonda başlık üst çubukta; masaüstünde alt sayfada geri düğmesi başlığın yanında
    ScreenScaffold(page.title) {
        Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 18.dp)) {
            if (!compact && page != SettingsPage.MAIN) {
                ActionChip(Ico.ChevronLeft, Screen.SETTINGS.title, { state.settingsPage = SettingsPage.MAIN })
            }
            when (page) {
                SettingsPage.MAIN -> SettingsMain(state)
                SettingsPage.DATA -> DataPage(state)
                SettingsPage.NOTIFICATIONS -> NotificationSettingsPage(state)
                SettingsPage.ABOUT -> AboutPage(state)
            }
        }
    }
}

@Composable
private fun SettingsMain(state: AppState) {
    SettingsGroup(tr("Görünüm", "Appearance")) {
        SettingsRow(Ico.Sun, tr("Tema", "Theme"), tr("Uygulamanın açık ya da koyu görünümü", "Light or dark look of the app")) {}
        Segmented(
            ThemeMode.entries, state.theme, { it.label },
            icon = { when (it) { ThemeMode.SYSTEM -> Ico.Overview; ThemeMode.LIGHT -> Ico.Sun; ThemeMode.DARK -> Ico.Moon } },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        ) { state.setThemeMode(it, announce = false) }
        Divider()
        SettingsRow(Ico.Globe, tr("Dil", "Language"), tr("Uygulamanın dili", "App language")) {}
        Segmented(
            Language.entries, state.language, { it.nativeName }, icon = { Ico.Globe },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        ) { state.setLanguageValue(it) }
    }

    if (state.ai != null) SettingsGroup(tr("Yapay zekâ", "AI")) {
        Column(Modifier.padding(16.dp)) { AiKeySection(state, showTitle = false) }
    }

    SettingsGroup(tr("Gizlilik ve güvenlik", "Privacy & security")) {
        if (state.lock != null) {
            SettingsRow(Ico.Lock, tr("Uygulama kilidi", "App lock"),
                if (state.lockEnabled) state.lock.whenAsked.let { w -> tr("Açık · $w sorulur", "On · asked $w") }
                else tr("Kapalı", "Off"),
                onClick = { state.dialog = Dialog.LockSetup }) { Chevron() }
            Divider()
        }
        val warn = state.backup != null && backupNeedsAttention(state.backupStatus, state.today)
        val cards = state.statements.map { it.cardKey() }.distinct().size
        SettingsRow(
            if (warn) Ico.Alert else Ico.Folder, tr("Veriler", "Data"),
            buildString {
                append(tr("${state.statements.size} ekstre · $cards kart", "${state.statements.size} statements · $cards cards"))
                if (state.backup != null) append(" · " + backupLabel(state.backupStatus, state.today).replaceFirstChar { it.lowercase() })
            },
            iconColor = if (warn) Semantic.warning else null,
            onClick = { state.settingsPage = SettingsPage.DATA },
        ) {
            if (warn) Pill(tr("Yedek", "Backup"), Semantic.warning, Ico.Alert)
            Chevron()
        }
    }

    SettingsGroup(tr("Bildirimler", "Notifications")) {
        val off = NotificationType.entries.count { !state.isNotificationEnabled(it) }
        SettingsRow(Ico.Bell, tr("Bildirim ayarları", "Notification settings"),
            if (off == 0) tr("Tüm bildirimler açık", "All notifications on")
            else tr("${NotificationType.entries.size - off} / ${NotificationType.entries.size} tür açık", "${NotificationType.entries.size - off} of ${NotificationType.entries.size} types on"),
            onClick = { state.settingsPage = SettingsPage.NOTIFICATIONS }) { Chevron() }
    }

    SettingsGroup(tr("Hesap", "Account")) {
        SettingsRow(Ico.Person, tr("Hesap gerekmiyor", "No account needed"),
            tr("Budget hesapsız çalışır. Cihazlar arası taşıma şimdilik şifreli yedekle yapılır.",
                "Budget works without an account. For now, move data between devices with an encrypted backup.")) {}
    }

    SettingsGroup(tr("Hakkında", "About")) {
        SettingsRow(Ico.Info, "Budget", tr("Sürüm $APP_VERSION · yenilikler ve bilgiler", "Version $APP_VERSION · what's new and info"),
            onClick = { state.settingsPage = SettingsPage.ABOUT }) { Chevron() }
    }
}

// ---------------------------------------------------------------- Veriler

@Composable
private fun DataPage(state: AppState) {
    if (state.backup != null) {
        val warn = backupNeedsAttention(state.backupStatus, state.today)
        SettingsGroup(tr("Yedekleme", "Backup")) {
            Row(
                Modifier.fillMaxWidth().background(if (warn) Semantic.warning.copy(alpha = 0.10f) else Semantic.positive.copy(alpha = 0.08f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(if (warn) Ico.Alert else Ico.Shield, if (warn) Semantic.warning else Semantic.positive, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(backupLabel(state.backupStatus, state.today).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (warn) tr("Cihaz kaybolur, bozulur ya da uygulama silinirse veriler geri gelmez. Şifreli bir yedek alın.",
                            "If the device is lost or broken, or the app is deleted, data can't be recovered. Take an encrypted backup.")
                        else tr("Verileriniz şifreli yedekte güvende.", "Your data is safe in an encrypted backup."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Divider()
            SettingsRow(Ico.Shield, tr("Şimdi yedekle", "Back up now"), tr("Şifreli .erpyedek dosyası oluşturur", "Creates an encrypted .erpyedek file"),
                onClick = { state.dialog = Dialog.Backup() }) { Chevron() }
            Divider()
            SettingsRow(Ico.Undo, tr("Yedekten geri yükle", "Restore from backup"), tr("Şifreli .erpyedek dosyasından", "From an encrypted .erpyedek file"),
                onClick = { state.dialog = Dialog.Backup(restorePath = "") }) { Chevron() }
        }
    }

    if (state.fileImport || state.importScreenshots != null) SettingsGroup(tr("İçe aktar", "Import")) {
        if (state.pdfImport && state.fileImport) {
            SettingsRow(Ico.Upload, tr("Dosyadan içe aktar", "Import from file"),
                tr("PDF ekstre, Excel, CSV ya da fotoğraf; tanınmayan bankalar önizlemeyle eklenir", "PDF statement, Excel, CSV or photo; unrecognised banks are added after a preview"),
                onClick = { state.importStatements() }) { Chevron() }
            Divider()
        }
        state.importScreenshots?.let { shots ->
            SettingsRow(Ico.Image, tr("Ekran görüntüsünden ekle", "Add from screenshot"),
                tr("Banka uygulamasındaki son hareketler; son ekstreden sonrakiler eklenir", "Recent transactions in your bank app; those after the last statement are added"),
                onClick = shots) { Chevron() }
            if (state.fileImport) Divider()
        }
        if (state.fileImport) SettingsRow(Ico.Table, tr("CSV / Excel içe aktar", "Import CSV / Excel"),
            tr("Bankanın işlem dökümü ya da dışa aktarılmış abonelik listesi", "A bank transaction export or an exported subscription list"),
            onClick = { state.importCsv() }) { Chevron() }
    }

    if (state.fileExport) SettingsGroup(tr("Dışa aktar", "Export")) {
        SettingsRow(Ico.Repeat, tr("Abonelikler", "Subscriptions"),
            tr("${state.data.subscriptions.size} abonelik · CSV, geri içe aktarılabilir", "${state.data.subscriptions.size} subscriptions · CSV, can be imported back"),
            onClick = {
                state.saveTextFile(tr("abonelikler", "subscriptions") + "-${state.today}.csv",
                    erp.core.io.CsvExport.subscriptions(state.data.subscriptions, state.today))
            }) { Icon(Ico.Download, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
        if (state.statements.isNotEmpty()) {
            Divider()
            SettingsRow(Ico.Transactions, tr("İşlemler", "Transactions"),
                tr("Tüm ekstrelerdeki işlemler · CSV", "Transactions from all statements · CSV"),
                onClick = {
                    val rows = erp.core.budget.BudgetPlanner.uniqueTransactionRows(state.statements.toList()).sortedByDescending { it.second.date }
                    state.saveTextFile(tr("islemler", "transactions") + "-${state.today}.csv", erp.core.io.CsvExport.transactions(rows.map { (st, tx) ->
                        erp.core.io.CsvExport.TxRow(state.cardName(st), tx, state.categoryOf(tx), state.merchantName(tx.description), state.noteOf(st.cardKey(), tx))
                    }))
                }) { Icon(Ico.Download, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
        }
    }

    StatementManager(state)

    SettingsGroup(tr("Verileri sil", "Delete data")) {
        SettingsRow(Ico.Trash, tr("Verileri sil", "Delete data"),
            tr("Ekstre, abonelik, fatura… seçerek ya da hepsini birden", "Statements, subscriptions, bills… pick some or delete everything"),
            iconColor = Semantic.danger, onClick = { state.dialog = Dialog.DeleteData }) { Chevron() }
    }

    Hint(
        tr("Tüm veriler yalnızca bu cihazda, şifreli olarak saklanır; hiçbir sunucuya gönderilmez.",
            "All data is stored only on this device, encrypted, and is never sent to a server."),
        Modifier.padding(horizontal = 6.dp),
    )
}

/** Yüklenmiş ekstreler: kart kart, dönem dönem; yeniden okuma ve silme. */
@Composable
private fun StatementManager(state: AppState) {
    val info = remember(state.language, state.statementRevision) { runCatching { state.store.info() }.getOrDefault(emptyMap()) }
    val byCard = remember(state.language, state.statementRevision, state.cardLabels) {
        state.statements.toList().groupBy { it.cardKey() }.values
            .map { l -> l.sortedByDescending { it.statementDate } }
            .sortedByDescending { it.first().statementDate }
    }
    var expanded by remember { mutableStateOf(setOf<String>()) }

    SettingsGroup(tr("Yüklenen ekstreler", "Imported statements")) {
        if (byCard.isEmpty()) {
            SettingsRow(Ico.Folder, tr("Henüz ekstre yok", "No statements yet"),
                if (state.pdfImport) tr("Yukarıdan PDF ekstre ya da CSV yükleyin.", "Import a PDF statement or CSV above.")
                else tr("CSV yükleyin ya da yedekten geri yükleyin.", "Import a CSV or restore a backup.")) {}
        }
        byCard.forEachIndexed { i, list ->
            if (i > 0) Divider()
            val first = list.first()
            val key = first.cardKey()
            val open = key in expanded
            val active = state.isCardActive(key)
            Row(
                Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - key else expanded + key }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(if (first.bank == Bank.OTHER) Ico.Table else Ico.Card, first.bank.gradient[1], 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.cardName(first), fontWeight = FontWeight.Medium)
                    Text(
                        tr("${list.size} ekstre · son ${first.statementDate.short()} ${first.statementDate.year}", "${list.size} statements · latest ${first.statementDate.short()} ${first.statementDate.year}") +
                            if (!active && first.bank != Bank.OTHER) tr(" · pasif", " · inactive") else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Ico.Chevron, null, Modifier.size(14.dp).rotate(if (open) 90f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) {
                list.forEach { st ->
                    val inf = info[st.id()]
                    Row(
                        Modifier.fillMaxWidth().padding(start = 64.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (st.bank == Bank.OTHER) tr("${st.transactions.size} işlem", "${st.transactions.size} transactions")
                                else st.statementDate.long(),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                listOfNotNull(
                                    if (st.bank != Bank.OTHER) tr("${st.transactions.size} işlem", "${st.transactions.size} transactions") else null,
                                    if (st.bank != Bank.OTHER && !st.reconciles) tr("tutarlar denk değil", "totals don't match") else null,
                                    inf?.importedAt?.take(10)?.let { tr("yüklendi $it", "imported $it") },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (st.bank != Bank.OTHER && !st.reconciles) Semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (inf?.outdated == true) Pill(tr("Eski okuyucu", "Old parser"), Semantic.warning)
                        if (st.bank != Bank.OTHER) IconAction(Ico.Refresh, tr("Yeniden oku", "Re-read"), { state.reparseStatement(st) })
                        IconAction(Ico.Trash, tr("Sil", "Delete"), { state.deleteStatement(st) }, tint = Semantic.danger)
                    }
                }
                Row(Modifier.padding(start = 56.dp, end = 12.dp, top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (first.bank != Bank.OTHER) ActionChip(
                        if (active) Ico.Pause else Ico.Play,
                        if (active) tr("Pasif yap", "Mark inactive") else tr("Aktif yap", "Mark active"),
                        { state.setCardActive(key, !active) },
                    )
                    ActionChip(Ico.Trash, tr("Kartı sil", "Delete card"), { state.dialog = Dialog.Confirm(
                tr("Kart silinsin mi?", "Delete card?"),
                tr("${state.cardNameOf(key)} kartının tüm ekstreleri, notları ve ödeme kayıtları silinecek. Hemen ardından \"Geri al\" ile geri getirebilirsiniz.",
                    "All statements, notes and payment records of ${state.cardNameOf(key)} will be deleted. You can bring them back right after with \"Undo\"."),
                tr("Kartı sil", "Delete card"),
            ) { state.deleteCard(key) } }, color = Semantic.danger)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Bildirim ayarları

@Composable
private fun NotificationSettingsPage(state: AppState) {
    SettingsGroup(tr("Bildirim merkezinde gösterilecekler", "Show in notification center")) {
        NotificationType.entries.forEachIndexed { i, t ->
            if (i > 0) Divider()
            val on = state.isNotificationEnabled(t)
            SettingsRow(t.icon, t.title, t.hint, iconColor = if (on) null else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { state.setNotificationEnabled(t, !on) }) {
                Switch(on, { state.setNotificationEnabled(t, it) })
            }
        }
    }
    if (state.systemNotifications) {
        SettingsGroup(tr("Sistem bildirimleri", "System notifications")) {
            SettingsRow(Ico.Clock, tr("Ödeme hatırlatmaları", "Payment reminders"),
                if (state.remindersWhileClosed) tr("Son ödemeye 2 gün kala ve son gün, sabah 10'da; uygulama kapalıyken de gelir", "2 days before and on the due date at 10 am, even when the app is closed")
                else tr("Son ödemeye 2 gün kala, uygulama açıkken sistem bildirimi", "System notification 2 days before a due date, while the app is open"),
                onClick = { state.setRemindersEnabledValue(!state.remindersEnabled) }) {
                Switch(state.remindersEnabled, { state.setRemindersEnabledValue(it) })
            }
        }
    }
}

// ---------------------------------------------------------------- Hakkında

/** Yalnızca yüklü sürümün yenilikleri gösterilir. */
private val whatsNewTr = listOf(
    "Varlıklarım: hesaplar (döviz ve altın kurla), yatırımlar, nakit cüzdan ve satılacaklar; net varlık özeti, acil durum fonu ve aylık geçmiş",
    "Alışveriş Listesi: hızlı ekleme, sık alınanlar, tahmini toplam ve market bütçesiyle karşılaştırma; bitirince nakit harcaması olarak kaydedilir",
    "Kısayollar ve Siri'den Harcama Ekle: tutar ve kategoriyi söyleyin, harcama kartınızın güncel hareketlerine eklensin",
    "Kart ödemesi seçilen hesaptan düşülür; nakit harcamalar bütçe ve istatistiklere sayılır",
)
private val whatsNewEn = listOf(
    "My Assets: accounts (with currency and gold rates), investments, cash wallet and items to sell; net worth summary, emergency fund and monthly history",
    "Shopping List: quick add, frequent items, estimated total and comparison with the groceries budget; saved as a cash expense when you finish",
    "Add Expense from Shortcuts and Siri: give the amount and category, and it's added to your card's recent transactions",
    "Card payments are deducted from the chosen account; cash expenses count toward budgets and statistics",
)

@Composable
private fun AboutPage(state: AppState) {
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)).padding(vertical = 26.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Logo(Modifier.size(72.dp))
        Spacer(Modifier.height(12.dp))
        Text("Budget", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(tr("Sürüm $APP_VERSION ($APP_BUILD)", "Version $APP_VERSION ($APP_BUILD)"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(
            tr("Kredi kartı ekstrelerinizi okuyup borç, faiz, taksit ve aylık bütçenizi tek yerde gösteren kişisel bütçe uygulaması. Abonelikleri, faturaları ve satın alma planlarını da takip eder.",
                "A personal budgeting app that reads your credit card statements and shows debt, interest, installments and your monthly budget in one place. It also tracks subscriptions, bills and purchase plans."),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SettingsGroup(tr("Bu sürümde yenilikler", "What's new in this version")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Sürüm $APP_VERSION", "Version $APP_VERSION"), fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp)); Pill(tr("Yüklü", "Installed"), Semantic.positive)
            }
            Spacer(Modifier.height(6.dp))
            (if (erp.core.text.L10n.english) whatsNewEn else whatsNewTr).forEach { item ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(14.dp))
                    Text(item, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    SettingsGroup(tr("Gizlilik", "Privacy")) {
        SettingsRow(Ico.Shield, tr("Verileriniz sizde kalır", "Your data stays with you"),
            tr("Ekstreler ve tüm kayıtlar bu cihazda, şifreli tutulur. Yapay zekâ anahtarı girdiyseniz içe aktardığınız belgeler okunmak için OpenRouter'a gönderilir. Reklam, izleme ya da analiz yoktur.",
                "Statements and all records are kept on this device, encrypted. If you entered an AI key, imported documents are sent to OpenRouter to be read. No ads, tracking or analytics.")) {}
    }

    SettingsGroup(tr("Hakkında", "About")) {
        SettingsRow(Ico.Book, tr("Açık kaynak lisansları", "Open source licenses"),
            tr("Inter yazı tipi · SIL Open Font License 1.1", "Inter typeface · SIL Open Font License 1.1")) {}
    }

    Text("© 2026 Budget", Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------------------------------------------------------------- Ortak parçalar

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(erp.core.text.upper(title), style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
            content = content,
        )
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector, title: String, subtitle: String?, iconColor: Color? = null,
    onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, iconColor ?: MaterialTheme.colorScheme.primary, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { trailing() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Chevron() = Icon(Ico.Chevron, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** Eşit genişlikte bölümlerden oluşan seçici (iOS segment denetimi gibi). */
@Composable
private fun <T> Segmented(options: List<T>, selected: T, text: (T) -> String, icon: (T) -> ImageVector, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { o ->
            val on = o == selected
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(o) }.padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon(o), null, Modifier.size(16.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(text(o), style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
