package erp.app.ui

import androidx.compose.animation.core.*
import erp.core.text.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import erp.core.analysis.daysBetween
import erp.core.model.CardStatement
import kotlinx.datetime.LocalDate

// ---------------------------------------------------------------- Logo

/** Uygulama işareti (Budget): geçişli zemin üzerinde bütçe paylarını gösteren halka ve ortada yükselen üç çubuk. */
fun DrawScope.drawLogo() {
    val s = size.minDimension
    drawRoundRect(
        Brush.linearGradient(HeroGradient, Offset.Zero, Offset(s, s)),
        size = Size(s, s), cornerRadius = CornerRadius(s * 0.24f),
    )
    // Halka: üç pay, yuvarlak uçlu; uçların taşmasını boşluk hesabına kat
    val r = s * 0.285f
    val w = s * 0.115f
    val gap = (w / 2 / r) * (180f / kotlin.math.PI.toFloat()) * 2 + 6f
    var start = -90f
    listOf(0.56f to Color.White, 0.27f to Color.White.copy(alpha = 0.47f), 0.17f to Color(0xFFFFC35A)).forEach { (frac, c) ->
        val span = 360f * frac
        drawArc(
            c, start + gap / 2, span - gap, false,
            Offset(s / 2 - r, s / 2 - r), Size(r * 2, r * 2), style = Stroke(w, cap = StrokeCap.Round),
        )
        start += span
    }
    // Çubuklar
    val bw = s * 0.058f
    val base = s * 0.605f
    listOf(0.095f, 0.15f, 0.21f).forEachIndexed { i, h ->
        val x = s * (0.5f + (i - 1) * 0.08f) - bw / 2
        drawRoundRect(Color.White, Offset(x, base - s * h), Size(bw, s * h), CornerRadius(bw / 2))
    }
}

object LogoPainter : Painter() {
    override val intrinsicSize = Size(512f, 512f)
    override fun DrawScope.onDraw() = drawLogo()
}

@Composable
fun Logo(modifier: Modifier = Modifier) = Canvas(modifier) { drawLogo() }

// ---------------------------------------------------------------- Banka kartı

/** Çip: altın geçişli küçük dikdörtgen ve kontak çizgileri. */
private fun DrawScope.drawChip(topLeft: Offset, w: Float, h: Float) {
    drawRoundRect(
        Brush.linearGradient(listOf(Color(0xFFF3D48B), Color(0xFFC79A3E), Color(0xFFEBC97A)), topLeft, topLeft + Offset(w, h)),
        topLeft, Size(w, h), CornerRadius(h * 0.22f),
    )
    val line = Color(0xFF8E6A22).copy(alpha = 0.55f)
    val sw = 1.2f
    drawLine(line, topLeft + Offset(0f, h * 0.36f), topLeft + Offset(w * 0.32f, h * 0.36f), sw)
    drawLine(line, topLeft + Offset(0f, h * 0.64f), topLeft + Offset(w * 0.32f, h * 0.64f), sw)
    drawLine(line, topLeft + Offset(w * 0.68f, h * 0.36f), topLeft + Offset(w, h * 0.36f), sw)
    drawLine(line, topLeft + Offset(w * 0.68f, h * 0.64f), topLeft + Offset(w, h * 0.64f), sw)
    drawRoundRect(line, topLeft + Offset(w * 0.32f, h * 0.2f), Size(w * 0.36f, h * 0.6f), CornerRadius(3f), style = Stroke(sw))
}

/** Temassız ödeme simgesi: dört eşmerkezli yay. */
private fun DrawScope.drawContactless(center: Offset, r: Float, color: Color) {
    for (i in 0 until 4) {
        val rr = r * (0.35f + i * 0.22f)
        drawArc(color, -50f, 100f, false, center - Offset(rr, rr), Size(rr * 2, rr * 2), style = Stroke(r * 0.12f, cap = StrokeCap.Round))
    }
}

/** Kartın arkasındaki süs: büyük yarı saydam halkalar ve dalga, üzerinden geçen ışık bandı. */
private fun DrawScope.drawCardDecor(colors: List<Color>, sheen: Float) {
    drawRect(Brush.linearGradient(colors, Offset.Zero, Offset(size.width, size.height)))
    val w = size.width
    val h = size.height
    for (i in 0 until 4) {
        drawCircle(Color.White.copy(alpha = 0.07f - i * 0.012f), h * (0.45f + i * 0.22f), Offset(w * 0.92f, h * 0.05f), style = Stroke(h * 0.05f))
    }
    val wave = Path().apply {
        moveTo(0f, h * 0.78f)
        cubicTo(w * 0.25f, h * 0.62f, w * 0.45f, h * 0.98f, w * 0.7f, h * 0.8f)
        cubicTo(w * 0.85f, h * 0.7f, w * 0.95f, h * 0.74f, w, h * 0.68f)
        lineTo(w, h); lineTo(0f, h); close()
    }
    drawPath(wave, Color.Black.copy(alpha = 0.12f))
    // Işık bandı: soldan sağa kayar, döngünün çoğunda görünmez kalır
    val x = -w * 0.6f + sheen * w * 3f
    drawRect(
        Brush.linearGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
            Offset(x, 0f), Offset(x + w * 0.35f, h),
        ),
    )
}

@Composable
fun BankCard(c: CardStatement, today: LocalDate, modifier: Modifier = Modifier, title: String = c.bank.displayName,
             due: LocalDate = if (daysBetween(today, c.dueDate) < 0 && c.nextDueDate != null) c.nextDueDate!! else c.dueDate, onClick: () -> Unit = {}) {
    // Çizimde okunur: kart her karede yeniden oluşturulmaz
    val sheen = rememberLoop(7000)
    val days = daysBetween(today, due)
    Box(
        modifier.height(212.dp).pressable(onClick, 1.025f).clip(RoundedCornerShape(22.dp))
            .drawBehind { drawCardDecor(c.bank.gradient, sheen.value) }.padding(20.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 1)
                Canvas(Modifier.size(22.dp)) { drawContactless(Offset(size.width * 0.2f, size.height / 2), size.width * 0.75f, Color.White.copy(alpha = 0.85f)) }
            }
            Spacer(Modifier.height(12.dp))
            Canvas(Modifier.size(40.dp, 30.dp)) { drawChip(Offset.Zero, size.width, size.height) }
            Spacer(Modifier.weight(1f))
            Text(tr("Ekstre borcu", "Statement balance"), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium)
            AnimatedMoney(c.totalDebt, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("••••  ${c.cardLast4}", color = Color.White.copy(alpha = 0.9f), letterSpacing = 2.sp, modifier = Modifier.weight(1f))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = if (days in 0..5) 0.95f else 0.18f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fg = if (days in 0..5) c.bank.gradient.first() else Color.White
                    Icon(Ico.Clock, null, Modifier.size(13.dp), tint = fg)
                    Spacer(Modifier.width(4.dp))
                    Text(tr(
                        "${due.short()} · ${when { days == 0 -> "bugün"; days < 0 -> "${-days} gün geçti"; else -> "$days gün" }}",
                        "${due.short()} · ${when { days == 0 -> "today"; days == -1 -> "1 day overdue"; days < 0 -> "${-days} days overdue"; days == 1 -> "1 day"; else -> "$days days" }}",
                    ), color = fg, style = MaterialTheme.typography.labelMedium)
                }
            }
            c.limitUsagePercent?.let { u ->
                Spacer(Modifier.height(10.dp))
                Meter((u / 100).toFloat(), color = Color.White, height = 4.dp, track = Color.White.copy(alpha = 0.22f))
            }
        }
    }
}

private fun Modifier.background(color: Color) = this.then(Modifier.drawBehind { drawRect(color) })

// ---------------------------------------------------------------- Boş durum çizimi

/** Üst üste iki ekstre kâğıdı ve üzerinde süzülen yükleme oku. */
@Composable
fun StatementIllustration(modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.outline
    val bob by rememberInfiniteTransition("bob").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), "bob",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun sheet(dx: Float, angle: Float, alpha: Float) = rotate(angle, Offset(w / 2 + dx, h * 0.62f)) {
            val tl = Offset(w * 0.27f + dx, h * 0.3f)
            val sz = Size(w * 0.46f, h * 0.62f)
            drawRoundRect(primary.copy(alpha = 0.10f * alpha), tl + Offset(6f, 8f), sz, CornerRadius(14f))
            drawRoundRect(paper, tl, sz, CornerRadius(14f))
            drawRoundRect(line, tl, sz, CornerRadius(14f), style = Stroke(2f))
            for (i in 0 until 5) {
                val y = tl.y + sz.height * (0.22f + i * 0.14f)
                drawLine(line, Offset(tl.x + sz.width * 0.14f, y), Offset(tl.x + sz.width * (if (i % 2 == 0) 0.86f else 0.6f), y), 4f, StrokeCap.Round)
            }
        }
        sheet(-w * 0.06f, -8f, 0.6f)
        sheet(w * 0.04f, 5f, 1f)
        // Ok
        translate(0f, -bob * h * 0.06f) {
            val c = Offset(w * 0.5f, h * 0.2f)
            drawCircle(primary, w * 0.11f, c)
            val a = w * 0.045f
            drawLine(Color.White, c + Offset(0f, a), c - Offset(0f, a), 6f, StrokeCap.Round)
            drawLine(Color.White, c - Offset(0f, a), c + Offset(-a * 0.8f, -a * 0.2f), 6f, StrokeCap.Round)
            drawLine(Color.White, c - Offset(0f, a), c + Offset(a * 0.8f, -a * 0.2f), 6f, StrokeCap.Round)
        }
    }
}

/**
 * Üst özet alanının arka planı: geçiş + yavaşça süzülen yarı saydam daireler. [progress] yalnızca çizimde okunur:
 * sürekli dönen animasyon ekranı her karede yeniden oluşturmaz (recompose), sadece bu katmanı yeniden boyar.
 */
fun Modifier.heroBackground(colors: List<Color>, progress: () -> Float) = this.drawBehind {
    val t = progress()
    drawRect(Brush.linearGradient(colors, Offset.Zero, Offset(size.width, size.height)))
    val w = size.width
    val h = size.height
    val phase = t * 2 * kotlin.math.PI.toFloat()
    drawCircle(Color.White.copy(alpha = 0.07f), h * 0.9f, Offset(w * 0.86f + kotlin.math.sin(phase) * 18f, h * 0.1f + kotlin.math.cos(phase) * 12f))
    drawCircle(Color.White.copy(alpha = 0.05f), h * 0.55f, Offset(w * 0.62f + kotlin.math.cos(phase) * 14f, h * 1.05f))
    drawCircle(Color.White.copy(alpha = 0.06f), h * 0.3f, Offset(w * 0.08f, h * 0.05f + kotlin.math.sin(phase) * 10f))
}
