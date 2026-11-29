package com.example.myapplication.pw21.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.pw21.domain.AtsStage
import com.example.myapplication.pw21.domain.BusMetrics
import com.example.myapplication.pw21.domain.BusSimulator
import com.example.myapplication.pw21.domain.Phase
import com.example.myapplication.pw21.domain.PhaseMath
import com.example.myapplication.pw21.domain.Quality
import com.example.myapplication.pw21.domain.SimState
import com.example.myapplication.pw21.domain.ThreePhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** Колірне маркування фаз. */
enum class PhasePalette(val label: String, val colors: List<Long>) {
    PUE("ПУЕ: жовтий, зелений, червоний", listOf(0xFFE0B000, 0xFF2E9E3E, 0xFFD32F2F)),
    IEC("IEC 60445: коричневий, чорний, сірий", listOf(0xFF8D5524, 0xFF424242, 0xFF9E9E9E)),
    CONTRAST("Контрастна (для дальтоніків)", listOf(0xFF0072B2, 0xFFE69F00, 0xFFCC79A7)),
}

/** Налаштування відображення векторної діаграми та осцилограми. */
data class PhasorDisplay(
    val palette: PhasePalette = PhasePalette.PUE,
    val zoom: Float = 1f,
    val showCurrents: Boolean = true,
    val rotate: Boolean = true,
    /** У скільки разів сповільнюється обертання векторів: 50 Гц / 50 = 1 оберт за секунду. */
    val slowdown: Float = 50f,
) {
    companion object {
        val ZOOM_RANGE = 0.5f..2f
        val SLOWDOWN_OPTIONS = listOf(25f, 50f, 100f)
    }
}

enum class Trend { UP, DOWN, FLAT }

data class TrendPoint(val time: Double, val frequency: Double, val voltage: Double, val loadKw: Double)

data class PowerFlowUiState(
    val sim: SimState = SimState(),
    val currents: ThreePhase = SimState().currents,
    val metrics: BusMetrics = SimState().metrics,
    val history: List<TrendPoint> = emptyList(),
    val display: PhasorDisplay = PhasorDisplay(),
    val selected: Phase? = null,
    val autoScenario: Boolean = false,
    val speed: Float = 1f,
) {
    val voltageQuality: Quality get() = Phase.entries.map { PhaseMath.voltageQuality(sim.voltages[it].rms) }.maxBy { it.ordinal }
    val frequencyQuality: Quality get() = PhaseMath.frequencyQuality(sim.frequency)
    val unbalanceQuality: Quality get() = PhaseMath.unbalanceQuality(metrics.unbalancePercent)
    val averageVoltage: Double get() = Phase.entries.sumOf { sim.voltages[it].rms } / 3

    /** Тенденція: порівняння з показником секунду тому (поріг — 0,05 Гц і 1 В). */
    fun frequencyTrend(): Trend = trend(history.firstOrNull { it.time >= sim.time - 1.0 }?.frequency, sim.frequency, 0.05)
    fun voltageTrend(): Trend = trend(history.firstOrNull { it.time >= sim.time - 1.0 }?.voltage, averageVoltage, 1.0)

    private fun trend(before: Double?, now: Double, threshold: Double) = when {
        before == null -> Trend.FLAT
        now - before > threshold -> Trend.UP
        before - now > threshold -> Trend.DOWN
        else -> Trend.FLAT
    }
}

/**
 * ViewModel ПЗ 21. Модель шини АВР крокує кожні [tickMs] мс, а результат публікується як StateFlow,
 * на який «реактивно» реагують анімовані компоненти. Потік кроків «холодний»: коли екран не
 * відображається (WhileSubscribed), модель зупиняється й не витрачає ресурси.
 */
class PowerFlowViewModel(
    private val simulator: BusSimulator = BusSimulator(),
    private val tickMs: Long = TICK_MS,
) : ViewModel() {
    private val sim = MutableStateFlow(SimState())
    private val display = MutableStateFlow(PhasorDisplay())
    private val selected = MutableStateFlow<Phase?>(null)
    private val speed = MutableStateFlow(1f)
    private val auto = MutableStateFlow(false)
    private var autoJob: Job? = null

    private data class Frame(val sim: SimState, val history: List<TrendPoint>)

    private val frames: Flow<Frame> = flow {
        while (true) {
            emit(sim.updateAndGet { simulator.step(it, tickMs / 1000.0 * speed.value) })
            delay(tickMs)
        }
    }.scan(Frame(SimState(), emptyList())) { frame, s ->
        val voltage = (s.voltages.a.rms + s.voltages.b.rms + s.voltages.c.rms) / 3
        Frame(s, (frame.history + TrendPoint(s.time, s.frequency, voltage, s.loadKw)).takeLast(HISTORY_SIZE))
    }

    val uiState: StateFlow<PowerFlowUiState> = combine(frames, display, selected, speed, auto) { frame, disp, sel, spd, isAuto ->
        PowerFlowUiState(
            sim = frame.sim,
            currents = frame.sim.currents,
            metrics = frame.sim.metrics,
            history = frame.history,
            display = disp,
            selected = sel,
            autoScenario = isAuto,
            speed = spd,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PowerFlowUiState())

    fun disconnectGrid() = sim.update { it.copy(gridAvailable = false) }

    fun restoreGrid() = sim.update { it.copy(gridAvailable = true) }

    fun setUnbalanced(value: Boolean) = sim.update { it.copy(unbalancedLoad = value) }

    fun setSpeed(value: Float) { speed.value = value.coerceIn(0.5f, 4f) }

    /** Повний сценарій: відключення мережі, робота від ДГУ протягом [outageSec] с модельного часу, повернення. */
    fun runScenario(outageSec: Double = 20.0) {
        autoJob?.cancel()
        auto.value = true
        autoJob = viewModelScope.launch {
            disconnectGrid()
            val start = sim.value.time
            while (sim.value.time - start < outageSec) delay(tickMs)
            restoreGrid()
            while (sim.value.stage != AtsStage.GRID) delay(tickMs)
            auto.value = false
        }
    }

    fun stopScenario() {
        autoJob?.cancel()
        auto.value = false
        restoreGrid()
    }

    /** Натискання на вектор: повторне натискання знімає виділення. */
    fun select(phase: Phase?) = selected.update { if (it == phase) null else phase }

    fun onDisplayChange(value: PhasorDisplay) {
        display.value = value.copy(zoom = value.zoom.coerceIn(PhasorDisplay.ZOOM_RANGE))
    }

    companion object {
        const val TICK_MS = 50L
        const val HISTORY_SIZE = 240 // 12 с при кроці 50 мс
    }
}
