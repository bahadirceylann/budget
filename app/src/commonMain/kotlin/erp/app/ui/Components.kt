package erp.app.ui

import androidx.compose.animation.animateColorAsState
import erp.core.text.tr
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.core.model.Money
import kotlinx.datetime.LocalDate

private val trMonths get() = erp.core.text.monthsShort
private val trMonthsLong get() = erp.core.text.monthsLong

fun LocalDate.short() = if (erp.core.text.L10n.english) "${trMonths[month.ordinal]} $day" else "$day ${trMonths[month.ordinal]}"
fun LocalDate.long() = if (erp.core.text.L10n.english) "${trMonthsLong[month.ordinal]} $day, $year" else "$day ${trMonthsLong[month.ordinal]} $year"
fun LocalDate.monthLabel() = "${trMonthsLong[month.ordinal]} $year"

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
            .animateContentSize(tween(220))
            .padding(padding),
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, trailing: @Composable (RowScope.() -> Unit)? = null) {
    if (LocalCompact.current && trailing != null) {
        FlowRow(
            modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                if (icon != null) {
                    Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                }
                Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
        return
    }
    Row(modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        trailing?.invoke(this)
    }
}

@Composable
fun Kpi(
    label: String, value: Money?, modifier: Modifier = Modifier, hint: String? = null,
    valueColor: Color = Color.Unspecified, icon: ImageVector? = null, accent: Color = MaterialTheme.colorScheme.primary,
    text: String? = null,
) {
    val compact = LocalCompact.current
    val size = if (compact) 19.sp else 24.sp
    Panel(modifier, padding = if (compact) 14.dp else 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { IconTile(icon, accent, if (compact) 28.dp else 32.dp); Spacer(Modifier.width(if (compact) 8.dp else 10.dp)) }
            Text(label, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
        if (value != null) AnimatedMoney(value, fontSize = size, fontWeight = FontWeight.SemiBold, color = valueColor)
        else Text(text ?: "", fontSize = size, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (hint != null) {
            Spacer(Modifier.height(4.dp))
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

/** Sayı değiştiğinde eski değerden yenisine sayarak geçer. */
@Composable
fun animatedMoney(target: Money, durationMs: Int = 650): Money {
    val progress = remember { Animatable(1f) }
    var from by remember { mutableStateOf(Money.ZERO) }
    var to by remember { mutableStateOf(Money.ZERO) }
    val current = Money(from.minor + ((to.minor - from.minor) * progress.value).toLong())
    val latest by rememberUpdatedState(current)
    LaunchedEffect(target) {
        from = latest; to = target
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
    }
    return current
}

@Composable
fun AnimatedMoney(
    value: Money, modifier: Modifier = Modifier, fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null, color: Color = Color.Unspecified, prefix: String = "", style: TextStyle = LocalTextStyle.current,
) {
    Text(prefix + animatedMoney(value).fmt(), modifier, fontSize = fontSize, fontWeight = fontWeight, color = color, maxLines = 1, style = style)
}

/** Yatay doluluk çubuğu, [fraction] 0..1 (1'i aşarsa kırmızı). Açılışta soldan dolar. */
@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, height: Dp = 8.dp,
          track: Color = MaterialTheme.colorScheme.surfaceVariant) {
    val target = fraction.coerceIn(0f, 1f)
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target) { anim.animateTo(target, tween(700, easing = FastOutSlowInEasing)) }
    val c = if (fraction > 1f) Semantic.danger else color
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(track)) {
        if (anim.value > 0f) Box(Modifier.fillMaxWidth(anim.value).fillMaxHeight().clip(RoundedCornerShape(50)).background(c))
    }
}

/** Halka grafik: dilimler sırayla dönerek çizilir. */
@Composable
fun Donut(slices: List<Pair<Float, Color>>, modifier: Modifier = Modifier, stroke: Dp = 14.dp, track: Color = MaterialTheme.colorScheme.surfaceVariant) {
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(slices.map { it.first }) { sweep.snapTo(0f); sweep.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val total = slices.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(0.0001f)
    Canvas(modifier) {
        val w = stroke.toPx()
        val inset = w / 2
        val arcSize = Size(size.minDimension - w, size.minDimension - w)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        var start = -90f
        slices.forEach { (v, c) ->
            val s = 360f * v / total * sweep.value
            if (s > 0.5f) drawArc(c, start + 1f, (s - 2f).coerceAtLeast(0.5f), false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
            start += s
        }
    }
}

@Composable
fun Dot(color: Color, size: Dp = 10.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

/** Renkli zemin üzerinde simge (banka uygulamalarındaki yuvarlak köşeli simge kutuları). */
@Composable
fun IconTile(icon: ImageVector, color: Color, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size * 0.52f), tint = color)
    }
}

@Composable
fun Pill(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(13.dp), tint = color); Spacer(Modifier.width(4.dp)) }
        Text(text, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Color.Unspecified, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(key, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = valueColor, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** Fareyle üzerine gelindiğinde hafifçe büyüyen tıklanabilir alan. */
@Composable
fun Modifier.pressable(onClick: () -> Unit, scale: Float = 1.03f): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val s by animateFloatAsState(if (hovered) scale else 1f, spring(stiffness = Spring.StiffnessMediumLow))
    return this.graphicsLayer { scaleX = s; scaleY = s }
        .pointerHoverIcon(PointerIcon.Hand)
        .clickable(source, null, onClick = onClick)
}

/** Satır: üzerine gelince arka planı belirginleşir; [content] fareyle üzerinde olup olmadığını alır. */
@Composable
fun HoverRow(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.(hovered: Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    // Klavyeyle (Tab) gelindiğinde de satır düğmeleri görünsün
    var focused by remember { mutableStateOf(false) }
    val active = hovered || focused
    val bg by animateColorAsState(if (active) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Color.Transparent, tween(150))
    Row(
        modifier.fillMaxWidth().background(bg).hoverable(source)
            .onFocusChanged { focused = it.hasFocus }
            .then(if (onClick != null) Modifier.clickable(source, null, onClick = onClick) else Modifier.focusable(interactionSource = source)),
        verticalAlignment = Alignment.CenterVertically,
    ) { content(active) }
}

/**
 * Satırın düzenle/sil gibi düğmeleri. Masaüstünde fareyle üzerine gelince ([visible]) satırın içinde görünür;
 * telefonda fare olmadığı için satır sonundaki üç nokta düğmesiyle açılan küçük bir menüde gösterilir.
 * (Satırın kendisine dokunmak ad ve tutar gibi alanları yerinde düzenlemeye ayrılmıştır.)
 */
/** Telefonda açık satır menüsünü kapatır: menüdeki bir düğmeye basılınca menü açık kalmasın. */
val LocalDismissRowMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun RowActions(visible: Boolean, content: @Composable RowScope.() -> Unit) {
    if (!LocalCompact.current) {
        if (visible) Row(verticalAlignment = Alignment.CenterVertically, content = content)
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(Ico.Dots, tr("Diğer işlemler", "More actions"), { open = true }, size = 32.dp)
        DropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            CompositionLocalProvider(LocalDismissRowMenu provides { open = false }) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
            }
        }
    }
}

/** Yalnızca simgeden oluşan düğme; üzerine gelince açıklaması görünür. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, size: Dp = 34.dp) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        val bg by animateColorAsState(if (hovered) tint.copy(alpha = 0.14f) else Color.Transparent, tween(120))
        val dismiss = LocalDismissRowMenu.current
        // Dokunmatikte parmakla isabet için en az 44 dp; simge aynı boyda kalır
        val box = if (LocalCompact.current) maxOf(size, 44.dp) else size
        Box(
            Modifier.size(box).clip(CircleShape).background(bg).hoverable(source)
                .pointerHoverIcon(PointerIcon.Hand).clickable(source, null) { onClick(); dismiss?.invoke() },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, Modifier.size(size * 0.55f), tint = tint) }
    }
}

/** Simge + yazılı küçük düğme. [filled] ise dolu renkli. */
@Composable
fun ActionChip(icon: ImageVector, label: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.primary, filled: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            filled -> if (hovered) color.copy(alpha = 0.88f) else color
            hovered -> color.copy(alpha = 0.18f)
            else -> color.copy(alpha = 0.10f)
        }, tween(120),
    )
    val dismiss = LocalDismissRowMenu.current
    val fg = when {
        !filled -> color
        color == MaterialTheme.colorScheme.primary -> MaterialTheme.colorScheme.onPrimary
        else -> Color.White
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(bg).hoverable(source).pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, null) { onClick(); dismiss?.invoke() }.padding(start = 10.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = fg)
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Banka uygulamalarındaki büyük hızlı işlem düğmesi: simge kutusu + altında etiket. */
@Composable
fun QuickAction(icon: ImageVector, label: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier, onDark: Boolean = false) {
    Column(modifier.pressable(onClick, 1.06f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(54.dp).clip(RoundedCornerShape(18.dp))
                .background(if (onDark) Color.White.copy(alpha = 0.16f) else color.copy(alpha = 0.13f))
                .border(1.dp, if (onDark) Color.White.copy(alpha = 0.22f) else Color.Transparent, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(26.dp), tint = if (onDark) Color.White else color) }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface,
            maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Yükleme beklenirken kartlarda dolaşan ışık efekti için ortak sonsuz döngü (0..1). */
@Composable
fun rememberLoop(durationMs: Int, delayMs: Int = 0): State<Float> =
    rememberInfiniteTransition("loop").animateFloat(
        0f, 1f, infiniteRepeatable(tween(durationMs, delayMs, LinearEasing), RepeatMode.Restart), "loop",
    )

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)


/** [ResponsiveRow] içindeki bir hücrenin genişliği. */
class ResponsiveScope internal constructor(private val mode: Int, private val rowScope: RowScope?) {
    /** Geniş düzende satırdaki pay ([weight]); dar düzende tam genişlik ya da iki sütundan biri. */
    fun Modifier.cell(weight: Float = 1f): Modifier = when (mode) {
        0 -> with(rowScope!!) { this@cell.weight(weight) }
        1 -> this.fillMaxWidth()
        else -> with(rowScope!!) { this@cell.weight(1f) }
    }
}

/**
 * Masaüstünde yan yana, telefonda alt alta (ya da [compactColumns] = 2 ise ikişerli) dizilen hücreler.
 * Hücreler genişliklerini `Modifier.cell(pay)` ile alır.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResponsiveRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 16.dp,
    compactColumns: Int = 1,
    compactSpacing: Dp = 12.dp,
    content: @Composable ResponsiveScope.() -> Unit,
) {
    when {
        !LocalCompact.current -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(spacing)) {
            ResponsiveScope(0, this).content()
        }
        compactColumns <= 1 -> Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(compactSpacing)) {
            ResponsiveScope(1, null).content()
        }
        else -> FlowRow(
            modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(compactSpacing),
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
            maxItemsInEachRow = compactColumns,
        ) { ResponsiveScope(2, this).content() }
    }
}

/**
 * Renkli özet alanı: geniş düzende solda ana tutar, sağda [sideWidth] genişliğinde döküm;
 * telefonda döküm ana tutarın altına iner.
 */
@Composable
fun HeroLayout(
    modifier: Modifier, sideWidth: Dp, compact: Boolean = LocalCompact.current,
    main: @Composable ColumnScope.() -> Unit, side: @Composable ColumnScope.() -> Unit,
) {
    if (compact) Column(modifier) {
        main()
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = side)
    } else Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), content = main)
        Column(Modifier.width(sideWidth), verticalArrangement = Arrangement.spacedBy(6.dp), content = side)
    }
}

/** Geniş düzende [wide], telefonda [compact] genişlik. */
@Composable
fun adaptive(wide: Dp, compact: Dp): Dp = if (LocalCompact.current) compact else wide

/** "Sırala: En yeni" biçiminde tek düğme; dokununca seçenekler listesi açılır. */
@Composable
fun <T> SortMenu(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ActionChip(Ico.Sort, erp.core.text.tr("Sırala: ", "Sort: ") + label(selected), { open = true })
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            options.forEach { o ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label(o), fontWeight = if (o == selected) FontWeight.SemiBold else FontWeight.Normal) },
                    trailingIcon = if (o == selected) { { Icon(Ico.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) } } else null,
                    onClick = { open = false; onSelect(o) },
                )
            }
        }
    }
}
