package com.example.myapplication.pw26.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.myapplication.pw26.domain.Level

@Composable
fun Level.color(): Color = when (this) {
    Level.OK -> MaterialTheme.colorScheme.primary
    Level.WARN -> Color(0xFFF9A825)
    Level.CRITICAL -> MaterialTheme.colorScheme.error
}

/**
 * Кругова шкала (власний компонент на Canvas): дуга 270°, анімоване заповнення пружиною
 * і плавна зміна кольору при переході між рівнями норма/попередження/критично.
 */
@Composable
fun RingGauge(
    percent: Double,
    level: Level,
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    val sweep by animateFloatAsState((percent.coerceIn(0.0, 100.0) / 100 * 270).toFloat(), spring(stiffness = Spring.StiffnessLow), label = "ring")
    val color by animateColorAsState(level.color(), label = "ringColor")
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier.size(size).semantics { contentDescription = "$caption $value" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.11f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = Offset(stroke / 2, stroke / 2)
            drawArc(track, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(color, 135f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Міні-графік історії (60 точок) із градієнтною заливкою. [max] = null — масштаб за максимумом даних
 * (для швидкості мережі), інакше фіксована шкала (відсотки). Пунктир показує поріг попередження.
 */
@Composable
fun Sparkline(
    values: List<Double>,
    color: Color,
    modifier: Modifier = Modifier,
    max: Double? = 100.0,
    threshold: Double? = null,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val warn = Color(0xFFF9A825)
    Canvas(modifier.fillMaxWidth().height(56.dp)) {
        val top = max ?: (values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        threshold?.let { t ->
            val y = (size.height * (1 - t / top)).toFloat()
            var x = 0f
            while (x < size.width) {
                drawLine(warn, Offset(x, y), Offset(x + 6f, y), 2f)
                x += 12f
            }
        }
        if (values.size < 2) return@Canvas
        val step = size.width / (com.example.myapplication.pw26.domain.ResourceMath.HISTORY - 1)
        val startX = size.width - step * (values.size - 1)
        val line = Path()
        values.forEachIndexed { i, v ->
            val x = startX + i * step
            val y = (size.height * (1 - (v / top).coerceIn(0.0, 1.0))).toFloat()
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        val area = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(startX, size.height)
            close()
        }
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, color, style = Stroke(3f, cap = StrokeCap.Round))
    }
}
