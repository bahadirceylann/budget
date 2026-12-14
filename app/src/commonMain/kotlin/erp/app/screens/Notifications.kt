package erp.app.screens

import androidx.compose.animation.core.MutableTransitionState
import erp.core.text.tr
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.scale
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.app.AppNotification
import erp.app.AppState
import erp.app.notifications
import erp.app.ui.*

/** Zil simgesi: okunmamış bildirim varsa üstünde sayı rozeti. */
@Composable
fun NotificationBell(state: AppState, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val items = remember(state.language, state.data, state.statementRevision, state.backupStatus, state.dismissedNotifications,
        state.disabledNotifications, state.cardLabels, state.cardStates, state.today) { notifications(state) }
    val unread = items.filter { !state.isNotificationRead(it.id) }
    val urgent = unread.any { it.kind == AppNotification.Kind.URGENT }
    Box {
        IconAction(Ico.Bell, if (unread.isNotEmpty()) tr("Bildirimler · ${unread.size} okunmamış", "Notifications · ${unread.size} unread") else tr("Bildirimler", "Notifications"),
            { state.dialog = erp.app.Dialog.Notifications }, size = size)
        if (unread.isNotEmpty()) Text(
            if (unread.size > 9) "9+" else unread.size.toString(),
            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = 4.dp)
                .clip(CircleShape).background(if (urgent) Semantic.danger else MaterialTheme.colorScheme.primary)
                .border(1.5.dp, MaterialTheme.colorScheme.background, CircleShape)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

/**
 * Sağ üstten açılan bildirim paneli. Paneli açmak bildirimleri okunmuş saymaz: bildirime dokununca ya da
 * "okundu" işaretlenince okunur. Silinen bildirim aynı durumda bir daha gösterilmez.
 */
@Composable
fun NotificationsPanel(state: AppState, onClose: () -> Unit) {
    val compact = LocalCompact.current
    val items = remember(state.language, state.data, state.statementRevision, state.backupStatus, state.dismissedNotifications,
        state.disabledNotifications, state.cardLabels, state.cardStates, state.today) { notifications(state) }
    val unread = items.count { !state.isNotificationRead(it.id) }
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClose),
    ) {
        AnimatedVisibility(
            appear,
            Modifier.align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(top = if (compact) 58.dp else 64.dp, end = if (compact) 10.dp else 24.dp, start = if (compact) 10.dp else 0.dp),
            enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { -it / 12 },
        ) {
            Column(
                (if (compact) Modifier.fillMaxWidth() else Modifier.width(420.dp))
                    .heightIn(max = if (compact) 560.dp else 620.dp)
                    .shadow(24.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    // Panelin içine dokunmak kapatmasın
                    .clickable(remember { MutableInteractionSource() }, null) {},
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Bildirimler", "Notifications"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (unread > 0) {
                        Spacer(Modifier.width(8.dp))
                        Pill(tr("$unread okunmamış", "$unread unread"), MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.weight(1f))
                    if (unread > 0) IconAction(Ico.Check, tr("Tümünü okundu işaretle", "Mark all as read"), { state.markNotificationsSeen(items.map { it.id }) })
                    if (items.isNotEmpty()) IconAction(Ico.Trash, tr("Tümünü sil", "Delete all"), { state.dismissNotifications(items.map { it.id }) })
                    IconAction(Ico.Close, tr("Kapat", "Close"), onClose)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (items.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        IconTile(Ico.Check, Semantic.positive, 48.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(tr("Her şey yolunda", "All good"), fontWeight = FontWeight.SemiBold)
                        Hint(tr("Yaklaşan ödeme, gecikme ya da uyarı yok.", "No upcoming payments, overdue items or warnings."))
                    }
                } else Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                    items.groupBy { it.kind }.forEach { (kind, list) ->
                        Text(erp.core.text.upper(kind.label), style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 4.dp))
                        list.forEach { n ->
                            key(n.id) {
                                SwipeableNotification(
                                    n, isNew = !state.isNotificationRead(n.id),
                                    onClick = { state.markNotificationsSeen(listOf(n.id)); onClose(); n.open(state) },
                                    onToggleRead = {
                                        if (state.isNotificationRead(n.id)) state.markNotificationsUnread(listOf(n.id))
                                        else state.markNotificationsSeen(listOf(n.id))
                                    },
                                    onDelete = { state.dismissNotifications(listOf(n.id)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Gmail'deki gibi kaydırılabilen bildirim: sola kaydırınca silinir; sağa kaydırınca okunmamışsa okundu,
 * okunmuşsa okunmadı işaretlenir. Satırın üçte birini geçmek ya da hızlıca fırlatmak yeter.
 * Silinen satır hızla dışarı kayıp kapanır, okundu/okunmadı işaretlenen yerine döner.
 */
@Composable
private fun SwipeableNotification(n: AppNotification, isNew: Boolean, onClick: () -> Unit, onToggleRead: () -> Unit, onDelete: () -> Unit) {
    var gone by remember { mutableStateOf(false) }
    var width by remember { mutableStateOf(1f) }
    var dx by remember { mutableStateOf(0f) }
    // Kaydırma başladığındaki durum: satır yerine dönerken arka plandaki yazı değişmesin
    var markRead by remember { mutableStateOf(isNew) }
    val scope = rememberCoroutineScope()
    val unread by rememberUpdatedState(isNew)
    val threshold = width * 0.3f
    suspend fun slideTo(target: Float, ms: Int) = animate(dx, target, animationSpec = tween(ms)) { v, _ -> dx = v }
    // Silme kararı verildi mi / uygulandı mı: panel animasyon bitmeden kapanırsa (coroutine iptal) silme kaybolmasın
    var pending by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }
    val deleteNow by rememberUpdatedState(onDelete)
    fun finishDelete() { if (!deleted) { deleted = true; deleteNow() } }
    fun delete() { pending = true; scope.launch { slideTo(-width, 110); gone = true } }
    LaunchedEffect(gone) { if (gone) { kotlinx.coroutines.delay(120); finishDelete() } }
    DisposableEffect(Unit) { onDispose { if (pending) finishDelete() } }

    AnimatedVisibility(!gone, exit = shrinkVertically(tween(110)) + fadeOut(tween(90))) {
        Box(Modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }) {
            SwipeBackground(dx, threshold, markRead)
            Box(
                Modifier.offset { IntOffset(dx.roundToInt(), 0) }.draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d -> dx = (dx + d).coerceIn(-width, width) },
                    onDragStarted = { if (dx == 0f) markRead = unread },
                    onDragStopped = { velocity ->
                        val fling = abs(velocity) > 900f
                        when {
                            dx < 0 && (dx < -threshold || (fling && velocity < 0)) -> delete()
                            dx > 0 && (dx > threshold || (fling && velocity > 0)) -> { onToggleRead(); slideTo(0f, 140) }
                            else -> slideTo(0f, 140)
                        }
                    },
                ),
            ) {
                NotificationRow(n, isNew, onClick, onToggleRead, onDelete = { delete() })
            }
        }
    }
}

@Composable
private fun BoxScope.SwipeBackground(dx: Float, threshold: Float, markRead: Boolean) {
    if (dx == 0f) return
    val delete = dx < 0
    val armed = abs(dx) > threshold
    val base = when {
        delete -> Semantic.danger
        markRead -> Semantic.positive
        else -> MaterialTheme.colorScheme.primary
    }
    val color by animateColorAsState(base.copy(alpha = if (armed) 1f else 0.55f), tween(90))
    val scale by animateFloatAsState(if (armed) 1.25f else 0.9f, tween(90))
    Row(
        Modifier.matchParentSize().background(color).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (delete) Arrangement.End else Arrangement.Start,
    ) {
        if (!delete) Icon(if (markRead) Ico.MailOpen else Ico.Mail, null, Modifier.size(22.dp).scale(scale), tint = Color.White)
        Spacer(Modifier.width(8.dp))
        Text(
            when { delete -> tr("Sil", "Delete"); markRead -> tr("Okundu", "Read"); else -> tr("Okunmadı", "Unread") },
            color = Color.White, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(8.dp))
        if (delete) Icon(Ico.Trash, null, Modifier.size(22.dp).scale(scale), tint = Color.White)
    }
}

@Composable
private fun NotificationRow(n: AppNotification, isNew: Boolean, onClick: () -> Unit, onToggleRead: () -> Unit, onDelete: () -> Unit) {
    Row(
        // Kaydırırken arka plan görünmesin diye satır opak
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick)
            .background(if (isNew) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else Color.Transparent)
            .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Solda zarf: kapalıysa okunmamış, açıksa okunmuş. Dokununca ya da sağa kaydırınca durum değişir
        AnimatedContent(
            isNew,
            transitionSpec = { (scaleIn(tween(160), 0.6f) + fadeIn(tween(160))) togetherWith (scaleOut(tween(120), 0.6f) + fadeOut(tween(120))) },
        ) { unread ->
            if (unread) IconAction(Ico.Mail, tr("Okundu olarak işaretle", "Mark as read"), onToggleRead, tint = MaterialTheme.colorScheme.primary, size = 32.dp)
            else IconAction(Ico.MailOpen, tr("Okunmadı olarak işaretle", "Mark as unread"), onToggleRead, size = 32.dp)
        }
        Spacer(Modifier.width(4.dp))
        Box {
            IconTile(n.icon, n.color, 38.dp)
            if (isNew) Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // Okunmamışlar kalın, okunmuşlar normal ve biraz soluk: okunanlar kutuda kalır, yalnızca silinenler gider
            Text(n.title, fontWeight = if (isNew) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (isNew) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(n.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (isNew) FontWeight.Medium else FontWeight.Normal)
        }
        Spacer(Modifier.width(4.dp))
        IconAction(Ico.Trash, tr("Sil", "Delete"), onDelete, size = 32.dp)
    }
}
