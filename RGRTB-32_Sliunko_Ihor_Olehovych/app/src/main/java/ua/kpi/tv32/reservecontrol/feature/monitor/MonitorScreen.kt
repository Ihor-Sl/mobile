package ua.kpi.tv32.reservecontrol.feature.monitor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.Phase
import ua.kpi.tv32.reservecontrol.domain.calc.PhaseMath
import ua.kpi.tv32.reservecontrol.domain.calc.Quality
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestState
import ua.kpi.tv32.reservecontrol.domain.usecase.TestStep
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.AtsDiagram
import ua.kpi.tv32.reservecontrol.ui.components.BatteryWidget
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.Oscillogram
import ua.kpi.tv32.reservecontrol.ui.components.PhasePalette
import ua.kpi.tv32.reservecontrol.ui.components.PhasorDiagram
import ua.kpi.tv32.reservecontrol.ui.components.PhasorDisplay
import ua.kpi.tv32.reservecontrol.ui.components.QualityGauge
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.Sparkline
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.TankWidget
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.colors
import ua.kpi.tv32.reservecontrol.ui.components.rememberRotation
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@Composable
fun MonitorScreen(
    siteId: String,
    onBack: () -> Unit,
    viewModel: MonitorViewModel = containerViewModel { MonitorViewModel(siteId, it.telemetry, it.settings, it.atsTests) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    CollectMessages(viewModel)
    AppScreen(title = state.config?.name ?: "Моніторинг", onBack = onBack) {
        val live = state.live
        if (live == null) {
            LoadingBox(text = "Очікуємо телеметрію…")
            return@AppScreen
        }
        AdaptivePanels(
            main = {
                StageBanner(state)
                SectionCard { AtsDiagram(live) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        "Напруга",
                        "${live.averageVoltage.fixed(0)} В",
                        Modifier.weight(1f),
                        PhaseMath.voltageQuality(live.averageVoltage).tone(),
                    )
                    MetricTile(
                        "Частота",
                        "${live.frequency.fixed(2)} Гц",
                        Modifier.weight(1f),
                        PhaseMath.frequencyQuality(live.frequency).tone(),
                    )
                    MetricTile("Потужність", "${live.loadKw.fixed(0)} кВт", Modifier.weight(1f))
                }
                ReservePanel(state)
                AlarmPanel(state)
                GaugePanel(state)
            },
            side = {
                TestPanel(state, canOperate, viewModel::startTest)
                if (canOperate) ControlPanel(state, viewModel)
                PhasorPanel(state, viewModel::onDisplay)
                SectionCard(title = "Навантаження за 30 с") { Sparkline(state.loadHistory) }
                SectionCard(title = "Журнал перемикань") {
                    live.events.reversed().take(8).forEach { InfoRow(it.stage.label, TimeText.timeSec(it.timeMs)) }
                }
            },
        )
    }
}

@Composable
private fun StageBanner(state: MonitorUiState) {
    val live = state.live ?: return
    val tone = when (live.stage.source) {
        SupplySource.GRID -> Tone.GOOD
        SupplySource.NONE -> Tone.BAD
        else -> Tone.WARN
    }
    val attempt = if (live.startAttempt > 1 && live.stage.source == SupplySource.UPS) " (спроба ${live.startAttempt})" else ""
    MessageBanner("${live.stage.label}$attempt. ${live.stage.description}", tone, Modifier.testTag("stage"))
}

/** Запаси: паливо, АКБ і прогноз часу роботи. */
@Composable
private fun ReservePanel(state: MonitorUiState) {
    val live = state.live ?: return
    val config = state.config ?: return
    SectionCard(title = "Запаси") {
        Row(Modifier.fillMaxWidth()) {
            if (config.tankL > 0) {
                val share = live.fuelL / config.tankL
                val tone = if (state.fuelHours < 2) Tone.BAD else if (state.fuelHours < 8) Tone.WARN else Tone.GOOD
                TankWidget(share, tone, "${live.fuelL.fixed(0)} л · ${(share * 100).fixed(0)} %", Modifier.weight(1f), marker = 0.25)
            }
            if (config.batteryKwh > 0) {
                val tone = if (live.socPercent <= 20) Tone.BAD else if (live.socPercent <= 40) Tone.WARN else Tone.GOOD
                BatteryWidget(live.socPercent / 100, tone, "АКБ ${live.socPercent.fixed(0)} %", Modifier.weight(1f))
            }
        }
        if (config.gensetKw > 0) InfoRow("Паливо на повне навантаження", TimeText.hours(state.fuelHours))
        InfoRow("Температура АКБ", "${live.batteryTempC.fixed(1)} °C")
    }
}

@Composable
private fun AlarmPanel(state: MonitorUiState) {
    SectionCard(title = "Порушення") {
        if (state.alarms.isEmpty()) Text("Відхилень немає", style = MaterialTheme.typography.bodyMedium)
        state.alarms.forEach { alarm ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(alarm.level.label, if (alarm.level == AlarmLevel.CRITICAL) Tone.BAD else Tone.WARN)
                Text(alarm.message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun GaugePanel(state: MonitorUiState) {
    val live = state.live ?: return
    val metrics = live.metrics
    val worst = Phase.entries.map { PhaseMath.voltageQuality(live.voltages[it].rms) }.maxBy { it.ordinal }
    SectionCard(title = "Якість електроенергії (ДСТУ EN 50160)") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QualityGauge(
                "Напруга",
                live.averageVoltage,
                "В",
                190.0..270.0,
                if (live.averageVoltage < 1) Quality.BAD else worst,
                state.voltageTrend,
                0,
                Modifier.weight(1f),
            )
            QualityGauge(
                "Частота",
                live.frequency,
                "Гц",
                48.0..52.0,
                PhaseMath.frequencyQuality(live.frequency),
                state.frequencyTrend,
                2,
                Modifier.weight(1f),
            )
        }
        InfoRow("Лінійні напруги", "${metrics.lineAB.fixed(0)} / ${metrics.lineBC.fixed(0)} / ${metrics.lineCA.fixed(0)} В")
        InfoRow("Несиметрія K2U", "${metrics.unbalancePercent.fixed(2)} %")
        InfoRow("Активна / реактивна", "${metrics.activeKw.fixed(0)} кВт / ${metrics.reactiveKvar.fixed(0)} квар")
        InfoRow("cos φ", metrics.powerFactor.fixed(2))
    }
}

@Composable
private fun TestPanel(state: MonitorUiState, canOperate: Boolean, onStart: () -> Unit) {
    val test = state.test
    SectionCard(title = "Випробування АВР") {
        TestStep.entries.forEach { step ->
            val running = test as? AtsTestState.Running
            val failed = (test as? AtsTestState.Failed)?.step
            val done = test is AtsTestState.Passed || (running != null && step.ordinal < running.step.ordinal) || (failed != null && step.ordinal < failed.ordinal)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    running?.step == step -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    failed == step -> Icon(AppIcons.Close, "Помилка", Modifier.size(20.dp), tint = Tone.BAD.colors().second)
                    done -> Icon(AppIcons.Check, "Виконано", Modifier.size(20.dp), tint = Tone.GOOD.colors().second)
                    else -> Icon(AppIcons.Chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
                }
                val attempt = if (running?.step == step && step == TestStep.GENSET_START && running.attempt > 0) " (спроба ${running.attempt})" else ""
                Text(step.label + attempt, style = MaterialTheme.typography.bodyMedium)
            }
        }
        when (test) {
            is AtsTestState.Passed -> MessageBanner(
                "Пройдено за ${test.seconds.fmt()} с, спроб пуску: ${test.attempts}",
                Tone.GOOD,
                Modifier.testTag("test_result"),
            )
            is AtsTestState.Failed -> MessageBanner("Не пройдено: ${test.reason}", Tone.BAD, Modifier.testTag("test_result"))
            else -> Unit
        }
        if (canOperate) {
            Button(
                onClick = onStart,
                enabled = test !is AtsTestState.Running && state.testBlocked == null,
                modifier = Modifier.fillMaxWidth().testTag("start_test"),
            ) {
                Text(if (test is AtsTestState.Running) "Триває…" else "Почати випробування")
            }
            if (test !is AtsTestState.Running) state.testBlocked?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        } else {
            Text(
                "Випробування доступні диспетчеру та головному енергетику",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ControlPanel(state: MonitorUiState, viewModel: MonitorViewModel) {
    val live = state.live ?: return
    val testing = state.test is AtsTestState.Running
    SectionCard(title = "Імітація подій") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = viewModel::cutGrid,
                enabled = live.gridAvailable && !testing,
                modifier = Modifier.weight(1f).testTag("cut_grid"),
            ) { Text("Вимкнути мережу") }
            OutlinedButton(
                onClick = viewModel::restoreGrid,
                enabled = !live.gridAvailable && !testing,
                modifier = Modifier.weight(1f).testTag("restore_grid"),
            ) { Text("Увімкнути") }
        }
        SwitchRow("Несиметричне навантаження", live.unbalanced, viewModel::setUnbalanced)
        Text(
            "Одна секунда відповідає хвилині витрати палива й заряду",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PhasorPanel(state: MonitorUiState, onDisplay: (PhasorDisplay) -> Unit) {
    val live = state.live ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Phase?>(null) }
    val d = state.display
    SectionCard {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.testTag("phasor_toggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Векторна діаграма та осцилограма",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(if (expanded) "Сховати" else "Показати", style = MaterialTheme.typography.labelMedium)
        }
        AnimatedVisibility(expanded) {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val rotation = rememberRotation(live.frequency, d)
                PhasorDiagram(
                    live.voltages,
                    live.currents,
                    rotation,
                    d,
                    selected,
                    { selected = if (selected == it) null else it },
                    Modifier.padding(horizontal = 24.dp),
                )
                Oscillogram(live.voltages, live.currents, live.frequency, rotation, d)
                selected?.let { p -> InfoRow("Фаза ${p.label}", "${live.voltages[p].rms.fixed(0)} В · ${live.currents[p].rms.fixed(0)} А") }
                ChipGroup(PhasePalette.entries, { it == d.palette }, { it.label }, { onDisplay(d.copy(palette = it)) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(d.rotate, { onDisplay(d.copy(rotate = !d.rotate)) }, { Text("Обертання") })
                    FilterChip(d.showCurrents, { onDisplay(d.copy(showCurrents = !d.showCurrents)) }, { Text("Струми") })
                }
            }
        }
    }
}
