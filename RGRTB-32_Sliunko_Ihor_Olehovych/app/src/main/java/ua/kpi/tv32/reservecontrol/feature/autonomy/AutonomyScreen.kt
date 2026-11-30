package ua.kpi.tv32.reservecontrol.feature.autonomy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyResult
import ua.kpi.tv32.reservecontrol.domain.calc.BatteryModel
import ua.kpi.tv32.reservecontrol.domain.calc.PowerModeAdvisor
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyField
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.NumberField
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.SliderRow
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.theme.color

@Composable
fun AutonomyScreen(
    siteId: String?,
    onBack: () -> Unit,
    viewModel: AutonomyViewModel = containerViewModel { AutonomyViewModel(siteId, it.sites, it.planning) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    CollectMessages(viewModel)
    AppScreen(title = "Калькулятор автономності", onBack = onBack) {
        val site = state.site
        if (site == null) {
            LoadingBox()
            return@AppScreen
        }
        AdaptivePanels(
            main = {
                DropdownField("Об'єкт", state.sites, site, { it.facility.name }, viewModel::selectSite)
                state.result?.let { ResultCard(it) }
                SectionCard(title = "Навантаження") {
                    val load = ua.kpi.tv32.reservecontrol.core.text.parseNumber(state.fields[AutonomyField.LOAD].orEmpty()) ?: 0.0
                    SliderRow(
                        "Частка повного навантаження",
                        "${(load / site.facility.totalLoadKw * 100).fixed(0)} %",
                        (load / site.facility.totalLoadKw).toFloat(),
                        0.05f..1.2f,
                        viewModel::setLoadShare,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Field(state, AutonomyField.LOAD, viewModel, Modifier.weight(1f))
                        TextButton(onClick = viewModel::criticalOnly) { Text("Критичне") }
                    }
                }
                SectionCard(title = "Джерела") {
                    Pair2(state, AutonomyField.GENSET, AutonomyField.RATE, viewModel)
                    Pair2(state, AutonomyField.FUEL, AutonomyField.TARGET, viewModel)
                    Pair2(state, AutonomyField.BATTERY, AutonomyField.SOC, viewModel)
                    Pair2(state, AutonomyField.EFFICIENCY, AutonomyField.TEMPERATURE, viewModel)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = viewModel::useForecastTemperature, modifier = Modifier.weight(1f)) { Text("Прогноз t°") }
                        if (canOperate) OutlinedButton(
                            onClick = viewModel::saveToRegistry,
                            enabled = state.errors.isEmpty(),
                            modifier = Modifier.weight(1f),
                        ) { Text("У реєстр") }
                    }
                }
            },
            side = {
                state.result?.let { r ->
                    SectionCard(title = "Профіль автономної роботи") {
                        ProfileChart(r)
                        Text(
                            "Натисніть графік, щоб побачити значення",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SectionCard(title = "Режими живлення") {
                    state.modes.forEachIndexed { i, m ->
                        if (i > 0) HorizontalDivider()
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(m.mode.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                StatusBadge("${m.utilizationPercent.fixed(0)} %", m.level.tone())
                            }
                            Text(
                                "${m.comment} · покриття ${m.coveragePercent.fixed(0)} % · ${PowerModeAdvisor.transferText(m.mode.transferSeconds)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun Field(state: AutonomyUiState, field: AutonomyField, viewModel: AutonomyViewModel, modifier: Modifier = Modifier) {
    NumberField(
        field.label,
        state.fields[field].orEmpty(),
        { viewModel.onField(field, it) },
        modifier,
        field.unit,
        state.errors[field],
        tag = "field_${field.name}",
    )
}

@Composable
private fun Pair2(state: AutonomyUiState, a: AutonomyField, b: AutonomyField, viewModel: AutonomyViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(state, a, viewModel, Modifier.weight(1f))
        Field(state, b, viewModel, Modifier.weight(1f))
    }
}

@Composable
private fun ResultCard(r: AutonomyResult) {
    val tone = if (r.meetsTarget) Tone.GOOD else if (r.totalHours >= r.targetHours / 2) Tone.WARN else Tone.BAD
    SectionCard(title = "Результат") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("Автономність", TimeText.hours(r.totalHours), Modifier.weight(1f).testTag("autonomy_total"), tone)
            MetricTile("Ціль", "${r.targetHours.fmt()} год", Modifier.weight(1f))
        }
        InfoRow("Від ДГУ", TimeText.hours(r.gensetHours))
        InfoRow("Від АКБ", TimeText.hours(r.batteryHours))
        InfoRow("Корисна енергія АКБ", "${r.usableKwh.fixed(1)} кВт·год (t° × ${r.temperatureFactor.fixed(2)})")
        InfoRow("Завантаження ДГУ", "${r.gensetLoadPercent.fixed(0)} %")
        InfoRow("Витрата палива", "${r.fuelRateLph.fixed(1)} л/год")
        when {
            r.overloaded -> MessageBanner("ДГУ перевантажений: нестачу потужності покриває АКБ", Tone.BAD)
            r.meetsTarget -> MessageBanner("Цільовий час забезпечено", Tone.GOOD)
            r.fuelShortageL != null -> MessageBanner("Долити щонайменше ${kotlin.math.ceil(r.fuelShortageL).fmt(0)} л палива", Tone.WARN)
            else -> MessageBanner("Лише паливом нестачу не покрити: зменште навантаження", Tone.BAD)
        }
    }
}

/** Заряд АКБ і рівень палива в часі; торкання показує значення в обраний момент. */
@Composable
private fun ProfileChart(r: AutonomyResult) {
    val battery = SupplySource.UPS.color()
    val fuel = SupplySource.GENSET.color()
    val axis = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    val cursorColor = MaterialTheme.colorScheme.primary
    val measurer = rememberTextMeasurer()
    var touch by remember(r) { mutableStateOf<Float?>(null) }
    Canvas(
        Modifier.fillMaxWidth().height(200.dp).testTag("profile_chart")
            .pointerInput(r) { detectTapGestures { touch = it.x / size.width } }
    ) {
        val left = 30.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        val top = 8.dp.toPx()
        val total = r.totalHours.coerceAtLeast(1e-6)
        fun x(t: Double) = left + ((size.width - left) * (t / total)).toFloat()
        fun y(percent: Double) = (bottom - (bottom - top) * percent / 100).toFloat()
        listOf(0, 25, 50, 75, 100).forEach { p ->
            drawLine(axis, Offset(left, y(p.toDouble())), Offset(size.width, y(p.toDouble())), 1.dp.toPx())
            drawText(measurer, "$p", Offset(0f, y(p.toDouble()) - 7.dp.toPx()), TextStyle(fontSize = 10.sp, color = text))
        }
        for (i in 0..4) {
            val t = total * i / 4
            val label = measurer.measure("${t.fixed(if (total < 10) 1 else 0)} год", TextStyle(fontSize = 10.sp, color = text))
            drawText(
                label,
                topLeft = Offset((x(t) - label.size.width / 2f).coerceIn(0f, size.width - label.size.width), bottom + 3.dp.toPx()),
            )
        }
        drawLine(
            Color(0xFFC62828),
            Offset(left, y(BatteryModel.RESERVE_PERCENT)),
            Offset(size.width, y(BatteryModel.RESERVE_PERCENT)),
            1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
        )
        fun curve(value: (Int) -> Double) = Path().apply {
            r.profile.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.timeHours), y(value(i))) else lineTo(x(p.timeHours), y(value(i))) }
        }
        drawPath(curve { r.profile[it].fuelPercent }, fuel, style = Stroke(3.dp.toPx()))
        drawPath(curve { r.profile[it].batteryPercent }, battery, style = Stroke(3.dp.toPx()))
        touch?.let { share ->
            val t = ((share * size.width - left) / (size.width - left)).coerceIn(0f, 1f) * total
            val p = r.profile.minBy { kotlin.math.abs(it.timeHours - t) }
            drawLine(cursorColor, Offset(x(p.timeHours), top), Offset(x(p.timeHours), bottom), 1.5.dp.toPx())
            val label = measurer.measure(
                "${TimeText.hours(p.timeHours)}: АКБ ${p.batteryPercent.fixed(0)} %, паливо ${p.fuelPercent.fixed(0)} %",
                TextStyle(fontSize = 11.sp, color = cursorColor),
            )
            drawText(label, topLeft = Offset((x(p.timeHours) - label.size.width / 2f).coerceIn(left, size.width - label.size.width), top))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("● АКБ", color = battery, style = MaterialTheme.typography.labelMedium)
        Text("● Паливо", color = fuel, style = MaterialTheme.typography.labelMedium)
        Text("– – незнижуваний залишок", color = Color(0xFFC62828), style = MaterialTheme.typography.labelMedium)
    }
}
