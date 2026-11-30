package ua.kpi.tv32.reservecontrol.feature.monitor

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.domain.calc.AlarmEvaluator
import ua.kpi.tv32.reservecontrol.domain.model.Alarm
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestRunner
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestState
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.components.PhasorDisplay
import ua.kpi.tv32.reservecontrol.ui.components.Trend

data class MonitorUiState(
    val live: LiveState? = null,
    val config: SiteConfig? = null,
    val alarms: List<Alarm> = emptyList(),
    val fuelHours: Double = 0.0,
    val test: AtsTestState = AtsTestState.Idle,
    val testBlocked: String? = null,
    val loadHistory: List<Double> = emptyList(),
    val frequencyHistory: List<Double> = emptyList(),
    val voltageTrend: Trend = Trend.FLAT,
    val frequencyTrend: Trend = Trend.FLAT,
    val display: PhasorDisplay = PhasorDisplay(),
)

/** Живий стан одного об'єкта: показники, тривоги, випробування АВР і керування вводом. */
class MonitorViewModel(
    private val siteId: String,
    private val telemetry: TelemetryRepository,
    settings: SettingsRepository,
    private val runner: AtsTestRunner,
) : MessageViewModel() {
    private val test = MutableStateFlow<AtsTestState>(AtsTestState.Idle)
    private val display = MutableStateFlow(PhasorDisplay())
    private var testJob: Job? = null

    private data class Frame(
        val live: LiveState? = null,
        val load: List<Double> = emptyList(),
        val frequency: List<Double> = emptyList(),
        val voltage: List<Double> = emptyList(),
    )

    private val frames = telemetry.live.map { it[siteId] }.scan(Frame()) { acc, s ->
        if (s == null) acc else Frame(
            s,
            (acc.load + s.loadKw).takeLast(HISTORY),
            (acc.frequency + s.frequency).takeLast(HISTORY),
            (acc.voltage + s.averageVoltage).takeLast(HISTORY),
        )
    }

    val state: StateFlow<MonitorUiState> = combine(
        frames,
        telemetry.configs,
        settings.thresholds,
        test,
        display,
    ) { frame, configs, thresholds, t, d ->
        val config = configs[siteId]
        val live = frame.live
        MonitorUiState(
            live = live,
            config = config,
            alarms = if (live != null && config != null) AlarmEvaluator.evaluate(live, config, thresholds) else emptyList(),
            fuelHours = if (live != null && config != null) AlarmEvaluator.fuelHours(live, config) else 0.0,
            test = t,
            testBlocked = if (t is AtsTestState.Running) null else runner.blockedReason(live, config),
            loadHistory = frame.load,
            frequencyHistory = frame.frequency,
            voltageTrend = trend(frame.voltage, 1.0),
            frequencyTrend = trend(frame.frequency, 0.05),
            display = d,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonitorUiState())

    fun cutGrid() = telemetry.cutGrid(siteId)

    fun restoreGrid() = telemetry.restoreGrid(siteId)

    fun setUnbalanced(value: Boolean) = telemetry.setUnbalanced(siteId, value)

    fun onDisplay(value: PhasorDisplay) { display.value = value }

    fun startTest() {
        if (testJob?.isActive == true) return
        testJob = viewModelScope.launch {
            runner.run(siteId).collect { s -> test.update { s } }
            when (val result = test.value) {
                is AtsTestState.Passed -> notify("Випробування пройдено, запис додано до журналу")
                is AtsTestState.Failed -> notify("Випробування не пройдено: ${result.reason}")
                else -> Unit
            }
        }
    }

    /** Порівняння з показником секунду тому (крок моделі 0,2 с). */
    private fun trend(values: List<Double>, threshold: Double): Trend {
        val before = values.getOrNull(values.size - 6) ?: return Trend.FLAT
        val diff = values.last() - before
        return when {
            diff > threshold -> Trend.UP
            diff < -threshold -> Trend.DOWN
            else -> Trend.FLAT
        }
    }

    private companion object {
        const val HISTORY = 150 // 30 с
    }
}
