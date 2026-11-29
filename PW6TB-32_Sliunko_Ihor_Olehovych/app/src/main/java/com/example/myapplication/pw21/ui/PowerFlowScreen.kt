package com.example.myapplication.pw21.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.pw21.domain.AtsStage
import com.example.myapplication.pw21.domain.BusSimulator
import com.example.myapplication.pw21.domain.Phase
import com.example.myapplication.pw21.domain.PhaseMath
import com.example.myapplication.pw21.viewmodel.PhasePalette
import com.example.myapplication.pw21.viewmodel.PhasorDisplay
import com.example.myapplication.pw21.viewmodel.PowerFlowUiState
import com.example.myapplication.pw21.viewmodel.PowerFlowViewModel
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.InfoRow
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.StatusBadge
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.fmt

/** Екран ПЗ 21: анімована мнемосхема АВР, векторна діаграма та осцилограма шини критичного навантаження. */
@Composable
fun PowerFlowScreen(viewModel: PowerFlowViewModel = viewModel { PowerFlowViewModel() }) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val rotation = rememberRotation(state.sim.frequency, state.display)
    AdaptivePanels(
        main = {
            ScreenTitle("Шина критичного навантаження", "Міська лікарня: мережа, ДГУ 250 кВА, ДБЖ 60 кВА")
            StageCard(state)
            SectionCard(title = "Мнемосхема АВР") { AtsDiagram(state.sim) }
            ControlsCard(state, viewModel)
            GaugesCard(state)
        },
        side = {
            SectionCard(title = "Векторна діаграма напруг і струмів") {
                PhasorDiagram(
                    voltages = state.sim.voltages,
                    currents = state.currents,
                    rotation = rotation,
                    display = state.display,
                    selected = state.selected,
                    onSelect = viewModel::select,
                )
                Text(
                    "Натисніть на кінець вектора, щоб побачити параметри фази",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PhaseInfo(state)
            }
            SectionCard(title = "Осцилограма, 2 періоди") {
                Oscillogram(state.sim.voltages, state.currents, state.sim.frequency, rotation, state.display)
                Legend(state.display)
            }
            DisplaySettings(state.display, viewModel::onDisplayChange)
            EventLog(state)
        },
    )
}

/** Картка етапу АВР: AnimatedContent плавно змінює опис, прогрес розгону ДГУ анімується. */
@Composable
private fun StageCard(state: PowerFlowUiState) {
    val sim = state.sim
    SectionCard(Modifier.testTag("stage_card")) {
        AnimatedContent(
            targetState = sim.stage,
            transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) },
            label = "stage",
        ) { stage ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadge(stage.source.label, when (stage.source) {
                        com.example.myapplication.pw21.domain.BusSource.GRID -> Tone.GOOD
                        com.example.myapplication.pw21.domain.BusSource.UPS -> Tone.WARN
                        com.example.myapplication.pw21.domain.BusSource.GENSET -> Tone.WARN
                    })
                    Text(stage.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("stage_label"))
                }
                Text(stage.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val progress = when (sim.stage) {
            AtsStage.OUTAGE -> (sim.stageTime / BusSimulator.START_DELAY).toFloat()
            AtsStage.GENSET_START -> (sim.gensetFreq / PhaseMath.NOMINAL_F).toFloat()
            AtsStage.RETURN_WAIT -> (sim.stageTime / BusSimulator.RETURN_DELAY).toFloat()
            else -> null
        }
        AnimatedVisibility(progress != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            val animated by animateFloatAsState((progress ?: 0f).coerceIn(0f, 1f), label = "progress")
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(progress = { animated }, modifier = Modifier.fillMaxWidth())
                Text(
                    when (sim.stage) {
                        AtsStage.GENSET_START -> "ДГУ: ${sim.gensetFreq.fmt(1)} Гц, ${sim.gensetVolt.fmt(0)} В — перемикання при ≥ 49,5 Гц і ≥ 218 В"
                        AtsStage.OUTAGE -> "Затримка пуску ДГУ: ${sim.stageTime.fmt(1)} з ${BusSimulator.START_DELAY.fmt(0)} с"
                        AtsStage.RETURN_WAIT -> "Стабільна мережа: ${sim.stageTime.fmt(1)} з ${BusSimulator.RETURN_DELAY.fmt(0)} с"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsCard(state: PowerFlowUiState, viewModel: PowerFlowViewModel) {
    SectionCard(title = "Керування сценарієм") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.sim.gridAvailable) {
                Button(onClick = viewModel::disconnectGrid, enabled = !state.autoScenario, modifier = Modifier.testTag("btn_disconnect")) { Text("Відключити мережу") }
            } else {
                Button(onClick = viewModel::restoreGrid, enabled = !state.autoScenario, modifier = Modifier.testTag("btn_restore")) { Text("Відновити мережу") }
            }
            if (state.autoScenario) {
                OutlinedButton(onClick = viewModel::stopScenario) { Text("Зупинити сценарій") }
            } else {
                OutlinedButton(onClick = { viewModel.runScenario() }) { Text("Авто-сценарій 20 с") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Несиметричне навантаження (фаза B +40 %)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = state.sim.unbalancedLoad, onCheckedChange = viewModel::setUnbalanced)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Швидкість моделі", style = MaterialTheme.typography.bodyMedium)
            listOf(0.5f, 1f, 2f).forEach { s ->
                FilterChip(selected = state.speed == s, onClick = { viewModel.setSpeed(s) }, label = { Text("×${s.toDouble().fmt(1)}") })
            }
        }
    }
}

@Composable
private fun GaugesCard(state: PowerFlowUiState) {
    val m = state.metrics
    SectionCard(title = "Якість електроенергії на шині") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QualityGauge("Частота", state.sim.frequency, "Гц", 45.0..55.0, state.frequencyQuality, state.frequencyTrend(), 2, Modifier.weight(1f))
            QualityGauge("Напруга (сер.)", state.averageVoltage, "В", 180.0..260.0, state.voltageQuality, state.voltageTrend(), 1, Modifier.weight(1f))
        }
        val freq = state.history.map { it.frequency }
        TrendLine(freq, 49.8..50.2, 47.5..51.0, MaterialTheme.colorScheme.primary)
        Text("Частота за 12 с, зелена смуга — норма ±0,2 Гц", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        InfoRow("Лінійні напруги AB / BC / CA", "${m.lineAB.fmt(0)} / ${m.lineBC.fmt(0)} / ${m.lineCA.fmt(0)} В")
        InfoRow("Несиметрія K2U", "${m.unbalancePercent.fmt(2)} %", valueColor = state.unbalanceQuality.tone().let { t -> if (t == Tone.GOOD) Color.Unspecified else Color(0xFFC62828) })
        InfoRow("Активна / реактивна потужність", "${m.activeKw.fmt(1)} кВт / ${m.reactiveKvar.fmt(1)} квар")
        InfoRow("Коефіцієнт потужності", m.powerFactor.fmt(3))
    }
}

/** Картка вибраної фази з'являється та змінює розмір плавно (animateContentSize). */
@Composable
private fun PhaseInfo(state: PowerFlowUiState) {
    Column(Modifier.fillMaxWidth().animateContentSize().testTag("phase_info")) {
        val phase = state.selected ?: return@Column
        val u = state.sim.voltages[phase]
        val i = state.currents[phase]
        val phi = u.angleDeg - i.angleDeg
        val color = Color(state.display.palette.colors[phase.ordinal])
        Text("Фаза ${phase.label}", style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.Bold)
        InfoRow("Напруга U${phase.label}", "${u.rms.fmt(1)} В ∠ ${u.angleDeg.fmt(1)}°")
        InfoRow("Струм I${phase.label}", "${i.rms.fmt(1)} А ∠ ${i.angleDeg.fmt(1)}°")
        InfoRow("Кут φ / cos φ", "${phi.fmt(1)}° / ${kotlin.math.cos(Math.toRadians(phi)).fmt(3)}")
        InfoRow("Активна потужність фази", "${(u.rms * i.rms * kotlin.math.cos(Math.toRadians(phi)) / 1000).fmt(1)} кВт")
        val next = Phase.entries[(phase.ordinal + 1) % 3]
        InfoRow("Лінійна U${phase.label}${next.label}", "${PhaseMath.lineVoltage(state.sim.voltages, phase, next).fmt(1)} В")
    }
}

@Composable
private fun Legend(display: PhasorDisplay) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Phase.entries.forEach { ph ->
            Text("● ${ph.label}", color = Color(display.palette.colors[ph.ordinal]), style = MaterialTheme.typography.labelLarge)
        }
        Text("суцільна — U, штрих — I", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplaySettings(display: PhasorDisplay, onChange: (PhasorDisplay) -> Unit) {
    SectionCard(title = "Налаштування відображення") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhasePalette.entries.forEach { p ->
                FilterChip(selected = display.palette == p, onClick = { onChange(display.copy(palette = p)) }, label = { Text(p.label.substringBefore(":")) })
            }
        }
        Text("Масштаб ×${display.zoom.toDouble().fmt(2)}", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = display.zoom,
            onValueChange = { onChange(display.copy(zoom = it)) },
            valueRange = PhasorDisplay.ZOOM_RANGE,
            steps = 5,
            modifier = Modifier.testTag("zoom_slider"),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Показувати струми", Modifier.weight(1f))
            Switch(checked = display.showCurrents, onCheckedChange = { onChange(display.copy(showCurrents = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Обертання векторів", Modifier.weight(1f))
            Switch(checked = display.rotate, onCheckedChange = { onChange(display.copy(rotate = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Сповільнення", style = MaterialTheme.typography.bodyMedium)
            PhasorDisplay.SLOWDOWN_OPTIONS.forEach { s ->
                FilterChip(selected = display.slowdown == s, onClick = { onChange(display.copy(slowdown = s)) }, label = { Text("1/${s.toInt()}") })
            }
        }
    }
}

@Composable
private fun EventLog(state: PowerFlowUiState) {
    SectionCard(title = "Журнал перемикань", modifier = Modifier.animateContentSize()) {
        state.sim.events.reversed().take(6).forEach { e ->
            InfoRow("${e.timeSec.fmt(1)} с", e.stage.label)
        }
    }
}
