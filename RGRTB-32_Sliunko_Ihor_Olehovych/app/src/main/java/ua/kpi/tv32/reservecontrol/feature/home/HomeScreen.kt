package ua.kpi.tv32.reservecontrol.feature.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.NavRow
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@Composable
fun HomeScreen(
    onSite: (String) -> Unit,
    onMonitor: (String) -> Unit,
    onAlerts: () -> Unit,
    onPlanning: () -> Unit,
    onAutonomy: () -> Unit,
    onSensors: () -> Unit,
    onReports: () -> Unit,
    onProfile: () -> Unit,
    viewModel: HomeViewModel = containerViewModel { HomeViewModel(it.sites, it.telemetry, it.alerts, it.planning) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session = LocalSession.current
    CollectMessages(viewModel)
    AppScreen(
        title = "РезервКонтроль",
        actions = { IconButton(onClick = onProfile, modifier = Modifier.testTag("open_profile")) { Icon(AppIcons.Person, "Профіль") } },
    ) {
        if (state.loading) {
            LoadingBox(text = "Готуємо дані…")
            return@AppScreen
        }
        AdaptivePanels(
            main = {
                if (session != null) {
                    Text(
                        "${session.name} · ${session.role.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.activeAlerts > 0) {
                    MessageBanner(
                        "Активних тривог: ${state.activeAlerts}",
                        Tone.BAD,
                        Modifier.clickable(onClick = onAlerts),
                    ) { Icon(AppIcons.Chevron, null) }
                }
                SectionCard(title = "Готовність резерву") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Норма", "${state.readiness.ready}", Modifier.weight(1f), Tone.GOOD)
                        MetricTile("Увага", "${state.readiness.limited}", Modifier.weight(1f), Tone.WARN)
                        MetricTile(
                            "Критично",
                            "${state.readiness.critical}",
                            Modifier.weight(1f),
                            if (state.readiness.critical > 0) Tone.BAD else Tone.GOOD,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Від мережі", "${state.bySource[SupplySource.GRID] ?: 0}", Modifier.weight(1f))
                        MetricTile(
                            "Від резерву",
                            "${state.onReserve.size}",
                            Modifier.weight(1f),
                            if (state.onReserve.isEmpty()) Tone.NEUTRAL else Tone.WARN,
                        )
                        MetricTile("Об'єктів", "${state.readiness.total}", Modifier.weight(1f))
                    }
                }
                if (state.onReserve.isNotEmpty()) {
                    SectionCard(Modifier.animateContentSize(), title = "Живляться від резерву") {
                        state.onReserve.forEach { SiteLine(it, onClick = { onMonitor(it.site.id) }) }
                    }
                }
                SectionCard(title = "Потребують уваги") {
                    if (state.problems.isEmpty()) Text("Критичних об'єктів немає", style = MaterialTheme.typography.bodyMedium)
                    state.problems.forEachIndexed { i, item ->
                        if (i > 0) HorizontalDivider()
                        SiteLine(item, onClick = { onSite(item.site.id) })
                    }
                }
            },
            side = {
                SectionCard(
                    title = "Відключення сьогодні",
                    action = { IconButton(onClick = onPlanning, modifier = Modifier.size(32.dp)) { Icon(AppIcons.Chevron, "Графік") } },
                ) {
                    if (state.planningError != null) MessageBanner("Графік недоступний: ${state.planningError}", Tone.WARN)
                    if (state.outages.isEmpty() && state.planningError == null) Text(
                        "До кінця доби відключень не заплановано",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    state.outages.forEach { o ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatusBadge("%02d–%02d".format(o.window.fromH, o.window.toH), if (o.activeNow) Tone.BAD else Tone.NEUTRAL)
                            Text(
                                "Черга ${o.queue}: ${o.sites.joinToString()}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                state.weather?.let { w ->
                    SectionCard(title = if (w.fromCache) "Погода (збережений прогноз)" else "Погода та резерв") {
                        InfoRow("Зараз", "${w.now.fmt()} °C")
                        InfoRow("Мінімум за 24 год", "${w.min24h.fmt()} °C")
                        InfoRow("Вітер до", "${w.maxWind.fmt()} м/с")
                        InfoRow("Ємність АКБ на морозі", "${(w.batteryFactor * 100).fixed(0)} %")
                        if (w.maxWind >= 15) MessageBanner("Сильний вітер: підвищений ризик аварій мережі", Tone.WARN)
                    }
                }
                SectionCard(title = "Інструменти") {
                    NavRow(AppIcons.Clock, "Калькулятор автономності", "Час роботи від АКБ і ДГУ", onAutonomy)
                    HorizontalDivider()
                    NavRow(
                        AppIcons.Speed,
                        "Обхід із сенсорами",
                        "Вібрація, освітлення, температура",
                        onSensors,
                        Modifier.testTag("open_sensors"),
                    )
                    HorizontalDivider()
                    NavRow(AppIcons.Chart, "Звіти PDF", "Стан резерву за період", onReports, Modifier.testTag("open_reports"))
                }
            },
        )
    }
}

@Composable
private fun SiteLine(item: HomeSite, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.site.facility.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${item.site.facility.type.label} · автономність ${TimeText.hours(item.assessment.totalHours)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val stage = item.stage
        if (stage != null && stage.source != SupplySource.GRID) StatusBadge(stage.source.label, Tone.WARN)
        else StatusBadge(item.site.facility.status.label, item.site.facility.status.tone())
    }
}
