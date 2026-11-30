package ua.kpi.tv32.reservecontrol.feature.sensors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ArcGauge
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.Sparkline
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.tone

/** Обхід об'єкта: телефон, прикладений до обладнання, працює як переносний вимірювач. */
@Composable
fun SensorsScreen(
    onBack: () -> Unit,
    viewModel: SensorsViewModel = containerViewModel { SensorsViewModel(it.sensors, it.settings, it.sites, it.alertCenter) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    CollectMessages(viewModel)
    AppScreen(title = "Обхід із сенсорами", onBack = onBack) {
        LazyVerticalGrid(
            GridCells.Adaptive(168.dp),
            Modifier.fillMaxSize().testTag("sensors"),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionCard {
                    val site = state.sites.firstOrNull { it.id == state.siteId }
                    if (site != null) DropdownField(
                        "Об'єкт обходу",
                        state.sites,
                        site,
                        { it.facility.name },
                        { viewModel.selectSite(it.id) },
                    )
                    SwitchRow(
                        "Режим обходу",
                        state.inspecting,
                        viewModel::setInspecting,
                        subtitle = "Перевищення порогу створює тривогу для об'єкта",
                        enabled = canOperate,
                    )
                    if (state.inspecting) MessageBanner(
                        "Створено тривог за обхід: ${state.raised}",
                        if (state.raised > 0) Tone.WARN else Tone.GOOD,
                    )
                }
            }
            items(
                state.cards,
                key = { it.channel },
            ) { card -> SensorCardView(card, canOperate, onThreshold = { viewModel.setThreshold(card.channel, it) }) }
        }
    }
}

@Composable
private fun SensorCardView(card: SensorCard, canOperate: Boolean, onThreshold: (Double) -> Unit) {
    val ch = card.channel
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(ch.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            if (!card.available) {
                Text(
                    "${ch.sourceLabel}: датчика немає в телефоні",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            val digits = if (ch == SensorChannel.LIGHT) 0 else if (ch.defaultThreshold <= 2) 2 else 1
            ArcGauge(
                card.loadPercent / 100,
                card.level.tone(),
                card.stats.last?.let { "${it.fixed(digits)} ${ch.unit}" } ?: "—",
                ch.sourceLabel,
                Modifier.fillMaxWidth(),
            )
            Sparkline(card.stats.history, threshold = card.threshold)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${if (ch.alarmAbove) "≥" else "≤"} ${card.threshold.fmt()} ${ch.unit}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(card.level.label, card.level.tone())
            }
            if (canOperate) Slider(
                value = card.threshold.toFloat(),
                onValueChange = { onThreshold((it * 10).toInt() / 10.0) },
                valueRange = ch.thresholdRange.start.toFloat()..ch.thresholdRange.endInclusive.toFloat(),
            )
        }
    }
}
