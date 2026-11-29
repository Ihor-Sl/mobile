package com.example.myapplication.pw21.domain

import kotlin.math.exp
import kotlin.math.sin

/** Джерело, від якого живиться шина критичного навантаження. */
enum class BusSource(val label: String) {
    GRID("Мережа"),
    UPS("ДБЖ"),
    GENSET("ДГУ"),
}

/** Етап роботи автоматичного вводу резерву (АВР). */
enum class AtsStage(val label: String, val description: String, val source: BusSource) {
    GRID("Живлення від мережі", "Основний ввід під напругою, ДГУ в режимі очікування", BusSource.GRID),
    OUTAGE("Зникла напруга мережі", "ДБЖ живить критичне навантаження, подано команду пуску ДГУ", BusSource.UPS),
    GENSET_START("Пуск ДГУ", "Розгін дизель-генератора до 50 Гц і збудження до 230 В", BusSource.UPS),
    GENSET("Живлення від ДГУ", "АВР перемкнув навантаження на дизель-генератор", BusSource.GENSET),
    RETURN_WAIT("Мережа відновлена", "Контроль стабільності мережі перед зворотним перемиканням", BusSource.GENSET),
}

data class SimEvent(val timeSec: Double, val stage: AtsStage)

/** Стан моделі шини АВР; час у секундах модельного часу. */
data class SimState(
    val stage: AtsStage = AtsStage.GRID,
    val stageTime: Double = 0.0,
    val time: Double = 0.0,
    val gridAvailable: Boolean = true,
    val unbalancedLoad: Boolean = false,
    val gensetFreq: Double = 0.0,
    val gensetVolt: Double = 0.0,
    val voltages: ThreePhase = BusSimulator.GRID_VOLTAGES,
    val frequency: Double = PhaseMath.NOMINAL_F,
    val loadKw: Double = BusSimulator.FULL_LOAD_KW,
    val events: List<SimEvent> = listOf(SimEvent(0.0, AtsStage.GRID)),
) {
    val currents: ThreePhase get() = PhaseMath.loadCurrents(voltages, loadKw, powerFactor, phaseShare)
    val powerFactor: Double get() = if (stage.source == BusSource.UPS) 0.98 else 0.92
    private val phaseShare get() = if (unbalancedLoad && stage.source != BusSource.UPS) Triple(1.0, 1.4, 1.0) else Triple(1.0, 1.0, 1.0)
    val metrics: BusMetrics get() = PhaseMath.metrics(voltages, currents)
}

/**
 * Модель переходів АВР і фізичних процесів на шині: зникнення мережі -> ДБЖ (2 с) -> розгін ДГУ (6 с) ->
 * перемикання на ДГУ з провалом частоти й напруги -> повернення мережі після 5 с стабільної напруги.
 * Вимірювані величини наближаються до цільових за законом інерційної ланки першого порядку,
 * тому дані змінюються плавно, як у реальних датчиків. Модель не залежить від Android і часу системи.
 */
class BusSimulator {

    fun step(s: SimState, dt: Double): SimState {
        val time = s.time + dt
        var stage = s.stage
        var stageTime = s.stageTime + dt
        when (s.stage) {
            AtsStage.GRID -> if (!s.gridAvailable) stage = AtsStage.OUTAGE
            AtsStage.OUTAGE -> when {
                s.gridAvailable -> stage = AtsStage.GRID
                stageTime >= START_DELAY -> stage = AtsStage.GENSET_START
            }
            AtsStage.GENSET_START -> when {
                s.gridAvailable -> stage = AtsStage.GRID
                gensetReady(s) -> stage = AtsStage.GENSET
            }
            AtsStage.GENSET -> if (s.gridAvailable) stage = AtsStage.RETURN_WAIT
            AtsStage.RETURN_WAIT -> when {
                !s.gridAvailable -> stage = AtsStage.GENSET
                stageTime >= RETURN_DELAY -> stage = AtsStage.GRID
            }
        }
        val changed = stage != s.stage
        if (changed) stageTime = 0.0

        // Дизель-генератор: розгін за S-кривою, вибіг після зупинки
        val (gf, gv) = when (stage) {
            AtsStage.GENSET_START -> NOMINAL_F_G * smoothStep(stageTime / RAMP_TIME) to PhaseMath.NOMINAL_V * smoothStep((stageTime - 0.5) / RAMP_TIME)
            AtsStage.GENSET, AtsStage.RETURN_WAIT -> s.frequency to s.voltages.a.rms
            else -> lag(s.gensetFreq, 0.0, dt, RUNDOWN_TAU) to lag(s.gensetVolt, 0.0, dt, RUNDOWN_TAU)
        }

        // Цільові значення на шині залежно від джерела
        val targetVoltages = when (stage.source) {
            BusSource.GRID -> if (s.unbalancedLoad) GRID_UNBALANCED else GRID_VOLTAGES
            BusSource.UPS -> ThreePhase.balanced(PhaseMath.NOMINAL_V)
            BusSource.GENSET -> if (s.unbalancedLoad) GENSET_UNBALANCED else ThreePhase.balanced(PhaseMath.NOMINAL_V)
        }
        val targetLoad = if (stage.source == BusSource.UPS) CRITICAL_LOAD_KW else FULL_LOAD_KW

        var voltages = s.voltages
        var frequency = s.frequency
        var load = s.loadKw
        if (changed && stage == AtsStage.GENSET) {
            // Накид навантаження на ДГУ: провал частоти та напруги, які відновлюють регулятори
            frequency = LOAD_STEP_FREQ
            voltages = voltages.map { _, v -> Phasor(v.rms * LOAD_STEP_VOLT, v.angleDeg) }
            load = FULL_LOAD_KW
        }
        if (changed && stage.source == BusSource.UPS) load = CRITICAL_LOAD_KW // загальне навантаження знеструмлене

        val noise = 0.3 * sin(time * 7.3)
        voltages = ThreePhase(
            Phasor(lag(voltages.a.rms, targetVoltages.a.rms, dt, VOLT_TAU) + noise, targetVoltages.a.angleDeg),
            Phasor(lag(voltages.b.rms, targetVoltages.b.rms, dt, VOLT_TAU) - noise, targetVoltages.b.angleDeg),
            Phasor(lag(voltages.c.rms, targetVoltages.c.rms, dt, VOLT_TAU) + noise / 2, targetVoltages.c.angleDeg),
        )
        val freqTarget = PhaseMath.NOMINAL_F + 0.01 * sin(time * 1.7)
        frequency = lag(frequency, freqTarget, dt, if (stage.source == BusSource.GENSET) GOVERNOR_TAU else 0.2)
        load = lag(load, targetLoad, dt, LOAD_TAU)

        return s.copy(
            stage = stage,
            stageTime = stageTime,
            time = time,
            gensetFreq = gf,
            gensetVolt = gv,
            voltages = voltages,
            frequency = frequency,
            loadKw = load,
            events = if (changed) (s.events + SimEvent(time, stage)).takeLast(MAX_EVENTS) else s.events,
        )
    }

    /** ДГУ готовий прийняти навантаження, коли частота й напруга в межах ±1 % і ±5 %. */
    fun gensetReady(s: SimState) = s.gensetFreq in 49.5..50.5 && s.gensetVolt >= PhaseMath.NOMINAL_V * 0.95

    companion object {
        const val START_DELAY = 2.0
        const val RAMP_TIME = 6.0
        const val RETURN_DELAY = 5.0
        const val FULL_LOAD_KW = 180.0
        const val CRITICAL_LOAD_KW = 45.0
        const val LOAD_STEP_FREQ = 48.6
        const val LOAD_STEP_VOLT = 0.92
        const val VOLT_TAU = 0.35
        const val GOVERNOR_TAU = 0.9
        const val LOAD_TAU = 0.4
        const val RUNDOWN_TAU = 1.5
        const val MAX_EVENTS = 12
        private const val NOMINAL_F_G = 50.0

        val GRID_VOLTAGES = ThreePhase(Phasor(231.0, 0.0), Phasor(229.0, -120.0), Phasor(230.5, 120.0))
        /** Жорстка мережа: несиметричне навантаження майже не спотворює напругу. */
        val GRID_UNBALANCED = ThreePhase(Phasor(231.5, 0.0), Phasor(226.0, -120.6), Phasor(231.0, 120.0))
        /** ДГУ має значно більший внутрішній опір: фаза B «просідає» і зсувається. */
        val GENSET_UNBALANCED = ThreePhase(Phasor(232.5, 0.0), Phasor(216.0, -122.5), Phasor(231.0, 120.8))

        /** Інерційна ланка першого порядку: x -> x + (ціль − x)·(1 − e^(−dt/τ)). */
        fun lag(value: Double, target: Double, dt: Double, tau: Double): Double = value + (target - value) * (1 - exp(-dt / tau))

        fun smoothStep(x: Double): Double {
            val t = x.coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
    }
}
