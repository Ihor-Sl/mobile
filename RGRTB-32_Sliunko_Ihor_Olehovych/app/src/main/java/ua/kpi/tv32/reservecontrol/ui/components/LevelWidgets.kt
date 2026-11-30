package ua.kpi.tv32.reservecontrol.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Користувацькі компоненти для показників, яких немає в Material: бак, батарея, дугова шкала, міні-графік

/** Бак із паливом: рівень анімується, пунктир — поріг попередження. */
@Composable
fun TankWidget(level: Double, tone: Tone, label: String, modifier: Modifier = Modifier, marker: Double? = null) {
    val animated by animateFloatAsState(level.coerceIn(0.0, 1.0).toFloat(), tween(500), label = "tank")
    val color by animateColorAsState(tone.colors().second, label = "tankColor")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val outline = MaterialTheme.colorScheme.outline
    Column(modifier.semantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val w = min(size.width * 0.6f, 84.dp.toPx())
            val left = (size.width - w) / 2
            val rect = RoundRect(Rect(left, 6.dp.toPx(), left + w, size.height - 2.dp.toPx()), CornerRadius(14.dp.toPx()))
            val body = Path().apply { addRoundRect(rect) }
            drawPath(body, track)
            clipPath(body) {
                val top = rect.bottom - rect.height * animated
                val wave = Path().apply {
                    moveTo(left, size.height)
                    lineTo(left, top)
                    for (i in 0..24) {
                        val x = left + w * i / 24
                        lineTo(x, top + 3.dp.toPx() * sin(i / 24f * 2 * PI).toFloat())
                    }
                    lineTo(left + w, size.height)
                    close()
                }
                drawPath(wave, color.copy(alpha = 0.85f))
            }
            drawPath(body, outline, style = Stroke(2.dp.toPx()))
            drawRoundRect(outline, Offset(size.width / 2 - 10.dp.toPx(), 0f), Size(20.dp.toPx(), 6.dp.toPx()), CornerRadius(2.dp.toPx()))
            marker?.let {
                val y = rect.bottom - rect.height * it.coerceIn(0.0, 1.0).toFloat()
                drawLine(
                    outline,
                    Offset(left - 6.dp.toPx(), y),
                    Offset(left + w + 6.dp.toPx(), y),
                    1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                )
            }
        }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** Батарея з п'ятьма сегментами; неповний сегмент заповнюється частково. */
@Composable
fun BatteryWidget(level: Double, tone: Tone, label: String, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(level.coerceIn(0.0, 1.0).toFloat(), tween(500), label = "battery")
    val color by animateColorAsState(tone.colors().second, label = "batteryColor")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val outline = MaterialTheme.colorScheme.outline
    Column(modifier.semantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val w = min(size.width * 0.55f, 70.dp.toPx())
            val left = (size.width - w) / 2
            val top = 8.dp.toPx()
            val h = size.height - top - 2.dp.toPx()
            drawRoundRect(outline, Offset(size.width / 2 - 14.dp.toPx(), 0f), Size(28.dp.toPx(), top), CornerRadius(3.dp.toPx()))
            drawRoundRect(outline, Offset(left, top), Size(w, h), CornerRadius(10.dp.toPx()), style = Stroke(2.dp.toPx()))
            val gap = 4.dp.toPx()
            val segments = 5
            val segH = (h - gap * (segments + 1)) / segments
            for (i in 0 until segments) {
                val y = top + h - (i + 1) * (segH + gap)
                val fill = (animated * segments - i).coerceIn(0f, 1f)
                drawRoundRect(track, Offset(left + gap, y), Size(w - 2 * gap, segH), CornerRadius(4.dp.toPx()))
                drawRoundRect(color, Offset(left + gap, y + segH * (1 - fill)), Size(w - 2 * gap, segH * fill), CornerRadius(4.dp.toPx()))
            }
        }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** Дугова шкала 240° зі стрілкою: [load] — частка порогу (1 = поріг). */
@Composable
fun ArcGauge(load: Double, tone: Tone, value: String, caption: String, modifier: Modifier = Modifier) {
    val scale = 1.25f
    val animated by animateFloatAsState((load / scale).coerceIn(0.0, 1.0).toFloat(), tween(350), label = "arc")
    val color by animateColorAsState(tone.colors().second, label = "arcColor")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val needle = MaterialTheme.colorScheme.onSurface
    val (good, warn, bad) = Triple(Tone.GOOD.colors().second, Tone.WARN.colors().second, Tone.BAD.colors().second)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.35f)) {
            val start = 150f
            val sweep = 240f
            val stroke = 10.dp.toPx()
            val d = min(size.width, size.height / 0.78f) - stroke * 2.4f
            val topLeft = Offset((size.width - d) / 2, stroke * 1.2f)
            val arc = Size(d, d)
            val inset = stroke * 0.9f
            val zoneTop = topLeft - Offset(inset, inset)
            val zone = Size(d + 2 * inset, d + 2 * inset)
            // Зони: до 85 % порогу, до порогу, вище порогу
            drawArc(good, start, sweep * 0.85f / scale, false, zoneTop, zone, style = Stroke(3.dp.toPx()))
            drawArc(warn, start + sweep * 0.85f / scale, sweep * 0.15f / scale, false, zoneTop, zone, style = Stroke(3.dp.toPx()))
            drawArc(bad, start + sweep / scale, sweep * (1 - 1 / scale), false, zoneTop, zone, style = Stroke(3.dp.toPx()))
            drawArc(track, start, sweep, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(color, start, sweep * animated, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            val angle = Math.toRadians((start + sweep * animated).toDouble())
            val c = topLeft + Offset(d / 2, d / 2)
            val len = d / 2 - stroke * 1.4f
            drawLine(needle, c, c + Offset((cos(angle) * len).toFloat(), (sin(angle) * len).toFloat()), 3.dp.toPx(), StrokeCap.Round)
            drawCircle(needle, 5.dp.toPx(), c)
        }
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Міні-графік останніх значень із лінією порогу. */
@Composable
fun Sparkline(
    values: List<Double>,
    modifier: Modifier = Modifier,
    threshold: Double? = null,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val limit = Tone.BAD.colors().second
    Canvas(modifier.fillMaxWidth().height(48.dp)) {
        val all = values + listOfNotNull(threshold)
        if (all.isEmpty()) return@Canvas
        val low = minOf(all.min(), 0.0)
        val span = ((all.max() - low) * 1.15).takeIf { it > 1e-9 } ?: 1.0
        fun y(v: Double) = (size.height * (1 - (v - low) / span)).toFloat()
        threshold?.let { drawLine(limit, Offset(0f, y(it)), Offset(size.width, y(it)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))) }
        if (values.size < 2) return@Canvas
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
}
