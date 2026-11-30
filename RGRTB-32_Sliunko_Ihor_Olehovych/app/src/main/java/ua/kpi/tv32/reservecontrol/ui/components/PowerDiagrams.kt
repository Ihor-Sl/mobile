package ua.kpi.tv32.reservecontrol.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.domain.calc.Phase
import ua.kpi.tv32.reservecontrol.domain.calc.PhaseMath
import ua.kpi.tv32.reservecontrol.domain.calc.Quality
import ua.kpi.tv32.reservecontrol.domain.calc.ThreePhase
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.ui.theme.color

/** Колірне маркування фаз. */
enum class PhasePalette(val label: String, val colors: List<Long>) {
    PUE("ПУЕ", listOf(0xFFE0B000, 0xFF2E9E3E, 0xFFD32F2F)),
    IEC("IEC 60445", listOf(0xFF8D5524, 0xFF607D8B, 0xFF9E9E9E)),
    CONTRAST("Контрастна", listOf(0xFF0072B2, 0xFFE69F00, 0xFFCC79A7)),
}

/** Параметри відображення векторної діаграми та осцилограми. */
data class PhasorDisplay(
    val palette: PhasePalette = PhasePalette.PUE,
    val zoom: Float = 1f,
    val showCurrents: Boolean = true,
    val rotate: Boolean = true,
    /** Сповільнення обертання: 50 Гц / 50 = один оберт за секунду. */
    val slowdown: Float = 50f,
)

enum class Trend { UP, DOWN, FLAT }

/**
 * Кут повороту векторів (градуси), що накопичується за кадровим годинником Compose:
 * θ += 360° · f / сповільнення · Δt. Значення читається лише у фазі малювання,
 * тому обертання не викликає рекомпозицію — перемальовується тільки Canvas.
 */
@Composable
fun rememberRotation(frequency: Double, display: PhasorDisplay): State<Float> {
    val angle = remember { mutableFloatStateOf(0f) }
    val currentFreq by rememberUpdatedState(frequency)
    LaunchedEffect(display.rotate, display.slowdown) {
        if (!display.rotate) {
            angle.floatValue = 0f // «зупинений кадр»: фаза A завжди горизонтальна
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            // «Нескінченна» анімація: у UI-тестах вона призупиняється, і Compose вважає екран неактивним
            withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) {
                    val dt = (now - last) / 1e9f
                    angle.floatValue = (angle.floatValue + 360f * (currentFreq.toFloat() / display.slowdown) * dt) % 360f
                }
                last = now
            }
        }
    }
    return angle
}

/** Плавна інтерполяція між кроками моделі (20 Гц) для відображення з частотою кадрів екрана. */
@Composable
private fun animatedPhasors(values: ThreePhase): List<Pair<Float, Float>> = Phase.entries.map { ph ->
    val rms by animateFloatAsState(values[ph].rms.toFloat(), tween(120, easing = LinearEasing), label = "rms$ph")
    val ang by animateFloatAsState(values[ph].angleDeg.toFloat(), tween(300), label = "ang$ph")
    rms to ang
}

/**
 * Векторна (фазорна) діаграма трифазної шини — «компас» для напруг і струмів шести датчиків одночасно.
 * Вектори обертаються з частотою мережі (сповільнено) або показуються в «зупиненому кадрі».
 * Натискання біля кінця вектора виділяє фазу та показує картку з її параметрами.
 */
@Composable
fun PhasorDiagram(
    voltages: ThreePhase,
    currents: ThreePhase,
    rotation: State<Float>,
    display: PhasorDisplay,
    selected: Phase?,
    onSelect: (Phase?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val u = animatedPhasors(voltages)
    val i = animatedPhasors(currents)
    val colors = display.palette.colors.map { Color(it) }
    val axis = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val currentSelect by rememberUpdatedState(onSelect)
    val tips = remember { Array(6) { Offset.Zero } }

    Canvas(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .testTag("phasor_diagram")
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    // Найближчий кінець вектора напруги або струму в радіусі 40 dp
                    val nearest = tips.withIndex().minByOrNull { (it.value - tap).getDistance() }
                    val hit = nearest?.takeIf { (it.value - tap).getDistance() < 40.dp.toPx() }
                    currentSelect(hit?.let { Phase.entries[it.index % 3] })
                }
            }
    ) {
        val c = center
        val r = size.minDimension / 2 * 0.92f
        val vScale = r * 0.8f / PhaseMath.NOMINAL_V.toFloat() * display.zoom
        val iScale = r * 0.55f / 300f * display.zoom
        // Сітка: кола 25/50/75/100 % номінальної напруги та промені через 30°
        for (k in 1..4) drawCircle(axis, radius = r * 0.8f * display.zoom * k / 4, center = c, style = Stroke(1.dp.toPx()))
        for (deg in 0 until 360 step 30) {
            val a = Math.toRadians(deg.toDouble())
            drawLine(axis.copy(alpha = 0.5f), c, c + Offset((r * cos(a)).toFloat(), (-r * sin(a)).toFloat()), 1.dp.toPx())
        }
        drawText(
            measurer,
            "${(PhaseMath.NOMINAL_V / display.zoom).toInt()} В",
            c + Offset(r * 0.8f * display.zoom + 4f, -16.dp.toPx()),
            TextStyle(fontSize = 10.sp, color = label),
        )

        val theta = rotation.value
        Phase.entries.forEachIndexed { k, ph ->
            val alpha = if (selected == null || selected == ph) 1f else 0.35f
            val width = if (selected == ph) 5.dp.toPx() else 3.5.dp.toPx()
            val (rms, ang) = u[k]
            val tip = vectorTip(c, rms * vScale, ang + theta)
            tips[k] = tip
            arrow(c, tip, colors[k].copy(alpha = alpha), width)
            drawText(
                measurer,
                "U${ph.label}",
                tip + Offset(6f, -18f),
                TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors[k].copy(alpha = alpha)),
            )
            if (display.showCurrents) {
                val (irms, iang) = i[k]
                val itip = vectorTip(c, irms * iScale, iang + theta)
                tips[k + 3] = itip
                arrow(c, itip, colors[k].copy(alpha = alpha * 0.8f), 2.dp.toPx(), PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
                drawText(
                    measurer,
                    "I${ph.label}",
                    itip + Offset(4f, 2f),
                    TextStyle(fontSize = 11.sp, color = colors[k].copy(alpha = alpha)),
                )
            } else {
                tips[k + 3] = Offset(-1e6f, -1e6f)
            }
            if (selected == ph) drawCircle(colors[k].copy(alpha = 0.25f), radius = 14.dp.toPx(), center = tip)
        }
        drawCircle(label, radius = 3.dp.toPx(), center = c)
    }
}

private fun vectorTip(center: Offset, length: Float, angleDeg: Float): Offset {
    val a = Math.toRadians(angleDeg.toDouble())
    // Математичний кут: проти годинникової стрілки від осі X, вісь Y екрана спрямована вниз
    return center + Offset((length * cos(a)).toFloat(), (-length * sin(a)).toFloat())
}

private fun DrawScope.arrow(from: Offset, to: Offset, color: Color, width: Float, effect: PathEffect? = null) {
    drawLine(color, from, to, width, StrokeCap.Round, effect)
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = hypot(dx, dy)
    if (len < 8f) return
    val ux = dx / len
    val uy = dy / len
    val head = 12.dp.toPx().coerceAtMost(len / 2)
    val path = Path().apply {
        moveTo(to.x, to.y)
        lineTo(to.x - ux * head - uy * head * 0.45f, to.y - uy * head + ux * head * 0.45f)
        lineTo(to.x - ux * head + uy * head * 0.45f, to.y - uy * head - ux * head * 0.45f)
        close()
    }
    drawPath(path, color)
}

/**
 * Осцилограма миттєвих значень трьох фаз за 40 мс (два періоди 50 Гц).
 * Використовує той самий кут [rotation], що й векторна діаграма, тому хвилі «біжать» синхронно з векторами.
 */
@Composable
fun Oscillogram(
    voltages: ThreePhase,
    currents: ThreePhase,
    frequency: Double,
    rotation: State<Float>,
    display: PhasorDisplay,
    modifier: Modifier = Modifier,
) {
    val u = animatedPhasors(voltages)
    val i = animatedPhasors(currents)
    val freq by animateFloatAsState(frequency.toFloat(), tween(120, easing = LinearEasing), label = "freq")
    val colors = display.palette.colors.map { Color(it) }
    val axis = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    Canvas(modifier.fillMaxWidth().height(170.dp)) {
        val h2 = size.height / 2
        val window = 0.04f
        val vPeak = (sqrt(2.0) * 260).toFloat() / display.zoom
        val iPeak = (sqrt(2.0) * 400).toFloat() / display.zoom
        drawLine(axis, Offset(0f, h2), Offset(size.width, h2), 1.dp.toPx())
        for (k in 1..3) {
            val x = size.width * k / 4
            drawLine(axis.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
        drawText(measurer, "10 мс/под.", Offset(4f, 2f), TextStyle(fontSize = 10.sp, color = label))
        val theta = Math.toRadians(rotation.value.toDouble())
        val steps = 160
        Phase.entries.forEachIndexed { k, _ ->
            listOf(true, false).forEach { isVoltage ->
                if (!isVoltage && !display.showCurrents) return@forEach
                val (rms, ang) = if (isVoltage) u[k] else i[k]
                val peak = if (isVoltage) vPeak else iPeak
                val path = Path()
                for (s in 0..steps) {
                    val t = window * s / steps
                    val value = sqrt(2.0) * rms * sin(2 * PI * freq * t + Math.toRadians(ang.toDouble()) + theta)
                    val x = size.width * s / steps
                    val y = (h2 - value / peak * h2 * 0.95).toFloat().coerceIn(0f, size.height)
                    if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path,
                    colors[k].copy(alpha = if (isVoltage) 1f else 0.7f),
                    style = Stroke(
                        if (isVoltage) 2.5.dp.toPx() else 1.5.dp.toPx(),
                        pathEffect = if (isVoltage) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                    ),
                )
            }
        }
    }
}

/**
 * Мнемосхема АВР. updateTransition синхронно анімує всі властивості при зміні етапу:
 * положення контактів QF1/QF2, підсвічування живих ліній, колір шини та стан ДГУ.
 * Нескінченна анімація зсуву штрихів показує напрямок потоку енергії; швидкість залежить від навантаження.
 */
@Composable
fun AtsDiagram(sim: LiveState, modifier: Modifier = Modifier) {
    val transition = updateTransition(targetState = sim.stage, label = "ats")
    val qf1 by transition.animateFloat(
        transitionSpec = { spring(Spring.DampingRatioMediumBouncy) },
        label = "qf1",
    ) { if (it.source == SupplySource.GRID) 0f else 35f }
    val qf2 by transition.animateFloat(
        transitionSpec = { spring(Spring.DampingRatioMediumBouncy) },
        label = "qf2",
    ) { if (it.source == SupplySource.GENSET) 0f else -35f }
    val gridLive by transition.animateFloat(
        transitionSpec = { tween(400) },
        label = "gridLive",
    ) { if (it.source == SupplySource.GRID) 1f else 0f }
    val gensetLive by transition.animateFloat(
        transitionSpec = { tween(400) },
        label = "gensetLive",
    ) { if (it.source == SupplySource.GENSET) 1f else 0f }
    val batteryLive by transition.animateFloat(
        transitionSpec = { tween(400) },
        label = "battery",
    ) { if (it.source == SupplySource.UPS) 1f else 0f }
    val busColor by transition.animateColor(transitionSpec = { tween(600) }, label = "bus") { it.source.color() }
    val gensetColor by transition.animateColor(transitionSpec = { tween(600) }, label = "gensetNode") {
        when (it) {
            AtsStage.GENSET_START -> SupplySource.GENSET.color()
            AtsStage.GENSET, AtsStage.RETURN_WAIT -> Color(0xFF2E7D32)
            AtsStage.START_FAILED, AtsStage.BLACKOUT -> Color(0xFFC62828)
            else -> Color(0xFF9E9E9E)
        }
    }
    val flow = rememberInfiniteTransition(label = "flow")
    val dash by flow.animateFloat(
        0f,
        40f,
        infiniteRepeatable(
            tween((1600 * 45 / sim.loadKw.coerceAtLeast(20.0)).toInt().coerceIn(300, 1600), easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "dash",
    )
    val blink by flow.animateFloat(0.3f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "blink")

    val idle = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    val gridOk = sim.gridAvailable
    Canvas(modifier.fillMaxWidth().height(230.dp).testTag("ats_diagram")) {
        val w = size.width
        val gridX = w * 0.22f
        val genX = w * 0.78f
        val busY = 118.dp.toPx()
        val upsY = 160.dp.toPx()
        val critY = 210.dp.toPx()
        val sw = 4.dp.toPx()
        val flowEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 18f), -dash)

        fun line(a: Offset, b: Offset, live: Float, color: Color) {
            drawLine(idle, a, b, sw * 0.6f, StrokeCap.Round)
            if (live > 0.01f) drawLine(color.copy(alpha = live), a, b, sw, StrokeCap.Round, flowEffect)
        }

        // Джерела: мережа (із хрестиком, якщо напруги немає) і ДГУ
        node(Offset(gridX, 24.dp.toPx()), if (gridOk) SupplySource.GRID.color() else Color(0xFFC62828), "~", measurer)
        if (!gridOk) {
            val p = Offset(gridX, 24.dp.toPx())
            val d = 10.dp.toPx()
            drawLine(Color.White, p + Offset(-d, -d), p + Offset(d, d), 3.dp.toPx())
            drawLine(Color.White, p + Offset(-d, d), p + Offset(d, -d), 3.dp.toPx())
        }
        val genAlpha = if (sim.stage == AtsStage.GENSET_START) blink else 1f
        node(Offset(genX, 24.dp.toPx()), gensetColor.copy(alpha = genAlpha), "G", measurer)
        drawText(measurer, "Мережа", Offset(gridX + 22.dp.toPx(), 14.dp.toPx()), TextStyle(fontSize = 12.sp, color = text))
        drawText(measurer, "ДГУ", Offset(genX - 52.dp.toPx(), 14.dp.toPx()), TextStyle(fontSize = 12.sp, color = text))

        // Вводи з автоматами QF1, QF2
        line(Offset(gridX, 44.dp.toPx()), Offset(gridX, 70.dp.toPx()), gridLive, SupplySource.GRID.color())
        line(Offset(genX, 44.dp.toPx()), Offset(genX, 70.dp.toPx()), gensetLive, SupplySource.GENSET.color())
        breaker(Offset(gridX, 70.dp.toPx()), qf1, if (gridLive > 0.5f) SupplySource.GRID.color() else idle, "QF1", measurer, text)
        breaker(Offset(genX, 70.dp.toPx()), qf2, if (gensetLive > 0.5f) SupplySource.GENSET.color() else idle, "QF2", measurer, text)
        line(Offset(gridX, 94.dp.toPx()), Offset(gridX, busY), gridLive, SupplySource.GRID.color())
        line(Offset(genX, 94.dp.toPx()), Offset(genX, busY), gensetLive, SupplySource.GENSET.color())

        // Шина ВРЩ і загальне навантаження (знеструмлене під час живлення від ДБЖ)
        val busLive = (gridLive + gensetLive).coerceAtMost(1f)
        drawLine(idle, Offset(w * 0.1f, busY), Offset(w * 0.9f, busY), sw * 1.6f)
        drawLine(busColor.copy(alpha = busLive), Offset(w * 0.1f, busY), Offset(w * 0.9f, busY), sw * 1.6f)
        drawText(measurer, "Шина ВРЩ 0,4 кВ", Offset(w * 0.1f, busY + 6.dp.toPx()), TextStyle(fontSize = 11.sp, color = text))
        // Загальне (некритичне) навантаження — відгалуження вниз на правому кінці шини
        val feederX = w * 0.88f
        line(Offset(feederX, busY), Offset(feederX, busY + 26.dp.toPx()), busLive, busColor)
        drawPath(
            Path().apply {
                moveTo(feederX - 5.dp.toPx(), busY + 24.dp.toPx())
                lineTo(feederX + 5.dp.toPx(), busY + 24.dp.toPx())
                lineTo(feederX, busY + 32.dp.toPx())
                close()
            },
            if (busLive > 0.5f) busColor else idle,
        )
        val general = measurer.measure("Загальне", TextStyle(fontSize = 11.sp, color = text))
        drawText(general, topLeft = Offset(feederX - general.size.width / 2f, busY + 34.dp.toPx()))

        // ДБЖ з АКБ і критичне навантаження (живиться завжди — онлайн-ДБЖ)
        line(Offset(w * 0.5f, busY), Offset(w * 0.5f, upsY - 14.dp.toPx()), busLive, busColor)
        drawRoundRect(
            SupplySource.UPS.color(),
            Offset(w * 0.5f - 28.dp.toPx(), upsY - 14.dp.toPx()),
            Size(56.dp.toPx(), 28.dp.toPx()),
            CornerRadius(6.dp.toPx()),
        )
        drawText(
            measurer,
            "ДБЖ",
            Offset(w * 0.5f - 14.dp.toPx(), upsY - 9.dp.toPx()),
            TextStyle(fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold),
        )
        line(Offset(w * 0.5f + 28.dp.toPx(), upsY), Offset(w * 0.5f + 70.dp.toPx(), upsY), batteryLive, SupplySource.UPS.color())
        battery(
            Offset(w * 0.5f + 70.dp.toPx(), upsY - 10.dp.toPx()),
            if (batteryLive > 0.5f) SupplySource.UPS.color().copy(alpha = blink) else idle,
        )
        val akb = measurer.measure("АКБ", TextStyle(fontSize = 11.sp, color = text))
        drawText(akb, topLeft = Offset(w * 0.5f + 86.dp.toPx() - akb.size.width / 2f, upsY + 12.dp.toPx()))
        line(
            Offset(w * 0.5f, upsY + 14.dp.toPx()),
            Offset(w * 0.5f, critY - 8.dp.toPx()),
            if (sim.stage.source == SupplySource.NONE) 0f else 1f,
            sim.stage.source.color(),
        )
        drawText(
            measurer,
            "Навантаження ${sim.loadKw.fixed(0)} кВт",
            Offset(w * 0.5f - 68.dp.toPx(), critY - 6.dp.toPx()),
            TextStyle(fontSize = 12.sp, color = text, fontWeight = FontWeight.SemiBold),
        )
    }
}

private fun DrawScope.node(c: Offset, color: Color, symbol: String, measurer: TextMeasurer) {
    drawCircle(color, radius = 18.dp.toPx(), center = c)
    val layout = measurer.measure(symbol, TextStyle(fontSize = 16.sp, color = Color.White, fontWeight = FontWeight.Bold))
    drawText(layout, topLeft = c - Offset(layout.size.width / 2f, layout.size.height / 2f))
}

/** Автоматичний вимикач: рухомий контакт повертається на [angle] градусів (0 — замкнений). */
private fun DrawScope.breaker(top: Offset, angle: Float, color: Color, name: String, measurer: TextMeasurer, text: Color) {
    val len = 24.dp.toPx()
    drawCircle(color, radius = 3.dp.toPx(), center = top)
    drawCircle(color, radius = 3.dp.toPx(), center = top + Offset(0f, len))
    rotate(angle, pivot = top + Offset(0f, len)) {
        drawLine(color, top + Offset(0f, len), top, 3.dp.toPx(), StrokeCap.Round)
    }
    drawText(measurer, name, top + Offset(10.dp.toPx(), 4.dp.toPx()), TextStyle(fontSize = 11.sp, color = text))
}

private fun DrawScope.battery(topLeft: Offset, color: Color) {
    val w = 30.dp.toPx()
    val h = 20.dp.toPx()
    drawRoundRect(color, topLeft, Size(w, h), CornerRadius(3.dp.toPx()), style = Stroke(2.dp.toPx()))
    drawRect(color, topLeft + Offset(w, h * 0.3f), Size(4.dp.toPx(), h * 0.4f))
    drawRect(color, topLeft + Offset(3.dp.toPx(), 3.dp.toPx()), Size(w * 0.6f, h - 6.dp.toPx()))
}

/**
 * Напівкругла шкала зі стрілкою: положення анімується пружиною (animateFloatAsState),
 * колір — animateColorAsState відповідно до якості показника, стрілка тренду — AnimatedContent.
 */
@Composable
fun QualityGauge(
    title: String,
    value: Double,
    unit: String,
    range: ClosedFloatingPointRange<Double>,
    quality: Quality,
    trend: Trend,
    decimals: Int,
    modifier: Modifier = Modifier,
) {
    val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat()
    val animated by animateFloatAsState(fraction, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow), label = "gauge")
    val (bg, fg) = quality.tone().colors()
    val color by animateColorAsState(fg, tween(500), label = "gaugeColor")
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(64.dp)) {
            val stroke = 10.dp.toPx()
            val diameter = (size.width.coerceAtMost(size.height * 2) - stroke)
            val topLeft = Offset((size.width - diameter) / 2, stroke / 2)
            val arcSize = Size(diameter, diameter)
            drawArc(track, 180f, 180f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(bg, 180f, 180f * animated, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(color, 180f, 180f * animated, false, topLeft, arcSize, style = Stroke(stroke / 3, cap = StrokeCap.Round))
            val angle = Math.toRadians(180.0 + 180.0 * animated)
            val center = Offset(size.width / 2, topLeft.y + diameter / 2)
            val needle = diameter / 2 - stroke
            drawLine(
                color,
                center,
                center + Offset((needle * cos(angle)).toFloat(), (needle * sin(angle)).toFloat()),
                3.dp.toPx(),
                StrokeCap.Round,
            )
            drawCircle(color, 5.dp.toPx(), center)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${value.fixed(decimals)} $unit",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = color,
            )
            AnimatedContent(
                targetState = trend,
                transitionSpec = { (slideInVertically { if (targetState == Trend.UP) it else -it } + fadeIn()) togetherWith fadeOut() },
                label = "trend",
            ) { t ->
                Text(
                    when (t) { Trend.UP -> " ▲"; Trend.DOWN -> " ▼"; Trend.FLAT -> " •" },
                    color = when (t) { Trend.UP -> Color(0xFF2E7D32); Trend.DOWN -> Color(0xFFC62828); Trend.FLAT -> MaterialTheme.colorScheme.outline },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
    }
}

/** Міні-графік тренду: значення за останні секунди та смуга допустимого діапазону. */
@Composable
fun TrendLine(
    values: List<Double>,
    band: ClosedFloatingPointRange<Double>,
    range: ClosedFloatingPointRange<Double>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val bandColor = Tone.GOOD.colors().first
    Canvas(modifier.fillMaxWidth().height(56.dp)) {
        fun y(v: Double) = (size.height * (1 - (v - range.start) / (range.endInclusive - range.start))).toFloat().coerceIn(0f, size.height)
        drawRect(bandColor, Offset(0f, y(band.endInclusive)), Size(size.width, y(band.start) - y(band.endInclusive)))
        if (values.size < 2) return@Canvas
        val path = Path()
        values.forEachIndexed { k, v ->
            val x = size.width * k / (values.size - 1)
            if (k == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
}
