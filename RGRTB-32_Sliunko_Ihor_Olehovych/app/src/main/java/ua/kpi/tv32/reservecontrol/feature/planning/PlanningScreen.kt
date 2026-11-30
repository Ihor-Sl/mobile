package ua.kpi.tv32.reservecontrol.feature.planning

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
import ua.kpi.tv32.reservecontrol.domain.calc.BatteryModel
import ua.kpi.tv32.reservecontrol.domain.calc.Coverage
import ua.kpi.tv32.reservecontrol.domain.calc.OutagePlanner
import ua.kpi.tv32.reservecontrol.domain.calc.SiteForecast
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.colors
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@Composable
fun PlanningScreen(
    onSite: (String) -> Unit,
    onAutonomy: () -> Unit,
    viewModel: PlanningViewModel = containerViewModel { PlanningViewModel(it.sites, it.planning) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectMessages(viewModel)
    AppScreen(
        title = "Резерв і відключення",
        actions = { IconButton(onClick = viewModel::refresh, modifier = Modifier.testTag("refresh")) { Icon(AppIcons.Sync, "Оновити") } },
    ) {
        AdaptivePanels(
            main = {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    PlanDay.entries.forEachIndexed { i, day ->
                        SegmentedButton(
                            state.day == day,
                            { viewModel.setDay(day) },
                            SegmentedButtonDefaults.itemShape(i, PlanDay.entries.size),
                        ) { Text(day.label) }
                    }
                }
                state.retry?.let { MessageBanner(it, Tone.WARN, Modifier.testTag("retry_banner")) }
                state.error?.let { e ->
                    MessageBanner(
                        "${e.title}. ${e.message}",
                        Tone.BAD,
                        Modifier.testTag("error_banner"),
                    ) { TextButton(onClick = viewModel::refresh) { Text("Повторити") } }
                }
                state.cachedAt?.let { MessageBanner("Сервер недоступний. Графік збережено ${TimeText.dateTime(it)}", Tone.WARN, Modifier.testTag("cache_banner")) }
                if (state.loading && state.plan.isEmpty()) LoadingBox(text = "Завантажуємо графік…")
                if (!state.loading || state.plan.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            "Забезпечено",
                            "${state.summary.secured}",
                            Modifier.weight(1f),
                            Tone.GOOD,
                            state.filter == Coverage.SECURED,
                        ) { viewModel.setFilter(Coverage.SECURED) }
                        MetricTile(
                            "На межі",
                            "${state.summary.atRisk}",
                            Modifier.weight(1f),
                            Tone.WARN,
                            state.filter == Coverage.AT_RISK,
                        ) { viewModel.setFilter(Coverage.AT_RISK) }
                        MetricTile(
                            "Не вистачить",
                            "${state.summary.shortage}",
                            Modifier.weight(1f),
                            Tone.BAD,
                            state.filter == Coverage.SHORTAGE,
                        ) { viewModel.setFilter(Coverage.SHORTAGE) }
                    }
                    SectionCard(title = "Об'єкти на ${TimeText.date(state.date)}") {
                        if (state.plan.isEmpty()) Text("Немає об'єктів для вибраного стану", style = MaterialTheme.typography.bodyMedium)
                        state.plan.forEachIndexed { i, f ->
                            if (i > 0) HorizontalDivider()
                            ForecastRow(f, state.currentHour, onClick = { onSite(f.site.id) })
                        }
                    }
                }
            },
            side = {
                SectionCard(title = "Підсумок доби") {
                    InfoRow("Найдовше відключення за добу", "${state.summary.maxOutageH} год")
                    InfoRow("Потрібно підвезти палива", "${state.summary.fuelToDeliverL.fmt(0)} л")
                    InfoRow("Коефіцієнт запасу", OutagePlanner.SAFETY_FACTOR.fmt())
                    Button(
                        onClick = onAutonomy,
                        modifier = Modifier.fillMaxWidth().testTag("open_autonomy"),
                    ) { Text("Калькулятор автономності") }
                }
                SectionCard(title = "Погода") {
                    state.weatherNote?.let { MessageBanner(it, Tone.WARN) }
                    state.weather?.let { WeatherChart(it) }
                    SwitchRow("Враховувати температуру АКБ", state.useWeather, viewModel::setUseWeather)
                    InfoRow("Розрахункова температура", "${state.temperatureC.fmt()} °C")
                    InfoRow("Доступна ємність АКБ", "${(BatteryModel.temperatureFactor(state.temperatureC) * 100).fixed(0)} %")
                    Text(
                        "Прогноз: Open-Meteo",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

@Composable
private fun ForecastRow(f: SiteForecast, hour: Int?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp).testTag("forecast_${f.site.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.site.facility.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusBadge(f.coverage.label, f.coverage.tone())
        }
        DayTimeline(f, hour)
        Text(
            "Черга ${f.site.facility.queue} · без мережі ${f.requiredH.fmt(0)} год · резерв ${TimeText.hours(f.autonomyH)}" +
                (
                    if (f.fuelNeededL > 0) " · долити ${f.fuelNeededL.fmt(0)} л" else ""
                ) + (if (f.shedding) " · лише критичні споживачі" else ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Добова шкала: кольорові смуги — відключення, риска — поточна година. */
@Composable
private fun DayTimeline(f: SiteForecast, hour: Int?) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val color = f.coverage.tone().colors().second
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val r = CornerRadius(4.dp.toPx())
        drawRoundRect(track, size = size, cornerRadius = r)
        f.windows.forEach { w ->
            drawRoundRect(color, Offset(size.width * w.fromH / 24, 0f), Size(size.width * w.hours / 24, size.height), r)
        }
        hour?.let { drawLine(accent, Offset(size.width * it / 24, -3f), Offset(size.width * it / 24, size.height + 3f), 3.dp.toPx()) }
    }
}

/** Температура (лінія) та вітер (стовпчики) на найближчі дві доби. */
@Composable
private fun WeatherChart(weather: WeatherForecast) {
    val hours = weather.hours.filter { it.timeMs >= System.currentTimeMillis() - 3_600_000 }.take(48)
    if (hours.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val bar = MaterialTheme.colorScheme.secondaryContainer
    val axis = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val bottom = size.height - 18.dp.toPx()
        val low = hours.minOf { it.temperatureC } - 1
        val high = hours.maxOf { it.temperatureC } + 1
        val maxWind = hours.maxOf { it.windMs }.coerceAtLeast(1.0)
        val step = size.width / hours.size
        hours.forEachIndexed { i, h ->
            val barH = (h.windMs / maxWind * bottom * 0.5).toFloat()
            drawRect(bar, Offset(i * step, bottom - barH), Size(step * 0.8f, barH))
            if (i % 12 == 0) drawText(
                measurer,
                TimeText.time(h.timeMs),
                Offset(i * step, bottom + 2.dp.toPx()),
                TextStyle(fontSize = 10.sp, color = text),
            )
        }
        drawLine(axis, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
        val path = Path()
        hours.forEachIndexed { i, h ->
            val p = Offset(i * step + step / 2, (bottom * (1 - (h.temperatureC - low) / (high - low))).toFloat())
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, line, style = Stroke(2.5.dp.toPx()))
        drawText(measurer, "${high.minus(1).fixed(0)}°", Offset(2f, 0f), TextStyle(fontSize = 10.sp, color = line))
        drawText(
            measurer,
            "вітер до ${maxWind.fixed(0)} м/с",
            Offset(size.width - 92.dp.toPx(), 0f),
            TextStyle(fontSize = 10.sp, color = text),
        )
    }
}
