package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.OutageProgress
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.model.StageEvent
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Site
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Результат кроку моделі: [finished] заповнюється, коли живлення повернулось на мережу. */
data class StepResult(val state: LiveState, val finished: OutageProgress? = null)

/**
 * Модель шини АВР об'єкта: мережа → ДБЖ → пуск ДГУ (до трьох спроб) → ДГУ → повернення на мережу.
 * Електричні величини наближаються до цільових за законом інерційної ланки, а заряд АКБ і рівень палива
 * змінюються в прискореному модельному часі ([energyScale] модельних секунд за одну реальну).
 * Клас не залежить від Android і системного годинника, тому повністю перевіряється модульними тестами.
 */
class AtsSimulator(
    private val energyScale: Double = ENERGY_SCALE,
    private val startSucceeds: (facilityId: String, attempt: Int) -> Boolean = { _, _ -> true },
) {
    fun initial(c: SiteConfig, nowMs: Long) = LiveState(
        facilityId = c.facilityId,
        timeMs = nowMs,
        loadKw = c.totalLoadKw * LOAD_FACTOR,
        socPercent = c.socPercent,
        fuelL = c.fuelL,
        events = listOf(StageEvent(nowMs, AtsStage.GRID)),
        registryFuelL = c.fuelL,
        registrySoc = c.socPercent,
    )

    /** Зміни рівня палива чи заряду, внесені в реєстр оператором, модель приймає без перезапуску. */
    fun adopt(s: LiveState, c: SiteConfig): LiveState = s.copy(
        fuelL = if (c.fuelL != s.registryFuelL) c.fuelL else s.fuelL,
        socPercent = if (c.socPercent != s.registrySoc) c.socPercent else s.socPercent,
        registryFuelL = c.fuelL,
        registrySoc = c.socPercent,
    )

    fun step(s: LiveState, c: SiteConfig, dt: Double, nowMs: Long): StepResult {
        val (stage, attempt) = nextStage(s, c, dt)
        val changed = stage != s.stage
        val retry = stage == AtsStage.GENSET_START && attempt != s.startAttempt
        val stageTime = if (changed || retry) 0.0 else s.stageTime + dt
        val onUps = stage.source == SupplySource.UPS
        val upsHasEnergy = c.batteryKwh > 0 && s.socPercent > BatteryModel.RESERVE_PERCENT

        val targetLoad = when (stage.source) {
            SupplySource.GRID -> c.totalLoadKw
            SupplySource.GENSET -> if (c.gensetKw < c.totalLoadKw) c.criticalLoadKw else c.totalLoadKw
            SupplySource.UPS -> if (upsHasEnergy) c.criticalLoadKw else 0.0
            SupplySource.NONE -> 0.0
        } * LOAD_FACTOR
        val blackout = stage.source == SupplySource.NONE || (onUps && !upsHasEnergy)

        // ДГУ: розгін за S-кривою, робота на шину або вибіг після зупинки
        val (gensetFreq, gensetVolt) = when (stage) {
            AtsStage.GENSET_START -> PhaseMath.NOMINAL_F * smoothStep(stageTime / RAMP_TIME) to PhaseMath.NOMINAL_V * smoothStep((stageTime - 0.5) / RAMP_TIME)
            AtsStage.GENSET, AtsStage.RETURN_WAIT -> s.frequency to s.voltages.a.rms
            else -> lag(s.gensetFreq, 0.0, dt, RUNDOWN_TAU) to lag(s.gensetVolt, 0.0, dt, RUNDOWN_TAU)
        }

        var voltages = s.voltages
        var frequency = s.frequency
        var load = s.loadKw
        if (changed && stage == AtsStage.GENSET) {
            // Накид навантаження: провал частоти й напруги, які відновлюють регулятори
            frequency = LOAD_STEP_FREQ
            voltages = ThreePhase.balanced(PhaseMath.NOMINAL_V * LOAD_STEP_VOLT)
            load = targetLoad
        }
        if (changed && onUps) {
            load = targetLoad
            voltages = ThreePhase.balanced(PhaseMath.NOMINAL_V)
        }
        val target = when {
            blackout -> ThreePhase.balanced(0.0)
            stage.source == SupplySource.GRID -> if (s.unbalanced) GRID_UNBALANCED else LiveState.GRID_VOLTAGES
            stage.source == SupplySource.GENSET -> if (s.unbalanced) GENSET_UNBALANCED else ThreePhase.balanced(PhaseMath.NOMINAL_V)
            else -> ThreePhase.balanced(PhaseMath.NOMINAL_V)
        }
        val seconds = nowMs / 1000.0
        val noise = if (blackout) 0.0 else 0.3 * sin(seconds * 7.3)
        voltages = ThreePhase(
            Phasor((lag(voltages.a.rms, target.a.rms, dt, VOLT_TAU) + noise).coerceAtLeast(0.0), target.a.angleDeg),
            Phasor((lag(voltages.b.rms, target.b.rms, dt, VOLT_TAU) - noise).coerceAtLeast(0.0), target.b.angleDeg),
            Phasor((lag(voltages.c.rms, target.c.rms, dt, VOLT_TAU) + noise / 2).coerceAtLeast(0.0), target.c.angleDeg),
        )
        frequency = when {
            blackout -> lag(frequency, 0.0, dt, VOLT_TAU)
            else -> lag(
                frequency,
                PhaseMath.NOMINAL_F + 0.01 * sin(seconds * 1.7),
                dt,
                if (stage.source == SupplySource.GENSET) GOVERNOR_TAU else 0.2,
            )
        }
        val ripple = if (targetLoad > 0) 1 + 0.015 * sin(seconds * 0.9 + c.totalLoadKw) else 0.0
        load = lag(load, targetLoad * ripple, dt, LOAD_TAU)

        // Енергетичний баланс у модельному часі
        val modelHours = dt * energyScale / 3600
        val fuelRate = if (stage.source == SupplySource.GENSET) FuelModel.consumptionLph(c.fullLoadLph, load, c.gensetKw) else 0.0
        val fuel = (s.fuelL - fuelRate * modelHours).coerceAtLeast(0.0)
        val soc = when {
            c.batteryKwh <= 0 -> 0.0
            onUps && upsHasEnergy -> max(BatteryModel.RESERVE_PERCENT, s.socPercent - load / c.efficiency / c.batteryKwh * modelHours * 100)
            onUps || stage == AtsStage.BLACKOUT -> s.socPercent
            else -> (s.socPercent + CHARGE_PERCENT_PER_HOUR * modelHours).coerceAtMost(100.0)
        }
        val batteryTemp = lag(s.batteryTempC, if (onUps && upsHasEnergy) 33.0 else 24.0, dt, BATTERY_TEMP_TAU)

        val outage = progress(s, stage, attempt, nowMs, modelHours, load, fuelRate)
        val finished = if (stage == AtsStage.GRID && outage != null) outage else null
        val next = s.copy(
            stage = stage,
            stageTime = stageTime,
            timeMs = nowMs,
            voltages = voltages,
            frequency = frequency,
            loadKw = load,
            socPercent = soc,
            fuelL = fuel,
            batteryTempC = batteryTemp,
            gensetFreq = gensetFreq,
            gensetVolt = gensetVolt.coerceAtLeast(0.0),
            startAttempt = attempt,
            outage = if (finished != null) null else outage,
            events = if (changed) (s.events + StageEvent(nowMs, stage)).takeLast(MAX_EVENTS) else s.events,
        )
        return StepResult(next, finished)
    }

    /** Автомат станів АВР; другий елемент пари — номер спроби пуску ДГУ. */
    private fun nextStage(s: LiveState, c: SiteConfig, dt: Double): Pair<AtsStage, Int> {
        val time = s.stageTime + dt
        return when (s.stage) {
            AtsStage.GRID -> if (s.gridAvailable) AtsStage.GRID to 0 else AtsStage.OUTAGE to 0
            AtsStage.OUTAGE -> when {
                s.gridAvailable -> AtsStage.GRID to 0
                time < START_DELAY -> AtsStage.OUTAGE to 0
                c.gensetAvailable && s.fuelL > 0 -> AtsStage.GENSET_START to 1
                else -> AtsStage.START_FAILED to 0
            }
            AtsStage.GENSET_START -> when {
                s.gridAvailable -> AtsStage.GRID to s.startAttempt
                time < RAMP_TIME + START_CHECK -> AtsStage.GENSET_START to s.startAttempt
                startSucceeds(s.facilityId, s.startAttempt) -> AtsStage.GENSET to s.startAttempt
                s.startAttempt < MAX_START_ATTEMPTS -> AtsStage.GENSET_START to s.startAttempt + 1
                else -> AtsStage.START_FAILED to s.startAttempt
            }
            AtsStage.GENSET -> when {
                s.gridAvailable -> AtsStage.RETURN_WAIT to s.startAttempt
                s.fuelL <= 0 || !c.gensetAvailable -> AtsStage.START_FAILED to s.startAttempt
                else -> AtsStage.GENSET to s.startAttempt
            }
            AtsStage.RETURN_WAIT -> when {
                !s.gridAvailable -> AtsStage.GENSET to s.startAttempt
                time >= RETURN_DELAY -> AtsStage.GRID to s.startAttempt
                else -> AtsStage.RETURN_WAIT to s.startAttempt
            }
            AtsStage.START_FAILED -> when {
                s.gridAvailable -> AtsStage.GRID to s.startAttempt
                c.batteryKwh <= 0 || s.socPercent <= BatteryModel.RESERVE_PERCENT -> AtsStage.BLACKOUT to s.startAttempt
                else -> AtsStage.START_FAILED to s.startAttempt
            }
            AtsStage.BLACKOUT -> if (s.gridAvailable) AtsStage.GRID to s.startAttempt else AtsStage.BLACKOUT to s.startAttempt
        }
    }

    private fun progress(
        s: LiveState,
        stage: AtsStage,
        attempt: Int,
        nowMs: Long,
        modelHours: Double,
        load: Double,
        fuelRate: Double,
    ): OutageProgress? {
        val current = s.outage ?: if (stage != AtsStage.GRID) OutageProgress(nowMs, test = false) else return null
        return current.copy(
            modelMinutes = current.modelMinutes + modelHours * 60,
            energyKwh = current.energyKwh + if (stage.source == SupplySource.GRID) 0.0 else load * modelHours,
            fuelL = current.fuelL + fuelRate * modelHours,
            gensetMinutes = current.gensetMinutes + if (stage.source == SupplySource.GENSET) modelHours * 60 else 0.0,
            maxStartAttempt = maxOf(current.maxStartAttempt, attempt),
            failed = current.failed || stage == AtsStage.START_FAILED || stage == AtsStage.BLACKOUT,
        )
    }

    companion object {
        /** Одна реальна секунда дорівнює хвилині модельного часу для енергетичних процесів. */
        const val ENERGY_SCALE = 60.0
        const val START_DELAY = 2.0
        const val RAMP_TIME = 6.0
        const val START_CHECK = 0.4
        const val RETURN_DELAY = 5.0
        const val MAX_START_ATTEMPTS = 3
        const val LOAD_FACTOR = 0.9
        const val LOAD_STEP_FREQ = 48.6
        const val LOAD_STEP_VOLT = 0.92
        const val CHARGE_PERCENT_PER_HOUR = 12.0
        private const val VOLT_TAU = 0.35
        private const val GOVERNOR_TAU = 0.9
        private const val LOAD_TAU = 0.4
        private const val RUNDOWN_TAU = 1.5
        private const val BATTERY_TEMP_TAU = 40.0
        private const val MAX_EVENTS = 14

        val GRID_UNBALANCED = ThreePhase(Phasor(231.5, 0.0), Phasor(226.0, -120.6), Phasor(231.0, 120.0))
        /** ДГУ має більший внутрішній опір, тому несиметричне навантаження спотворює напругу. */
        val GENSET_UNBALANCED = ThreePhase(Phasor(232.5, 0.0), Phasor(210.0, -124.0), Phasor(231.0, 121.5))

        /** Інерційна ланка першого порядку: x → x + (ціль − x)·(1 − e^(−dt/τ)). */
        fun lag(value: Double, target: Double, dt: Double, tau: Double): Double = value + (target - value) * (1 - exp(-dt / tau))

        fun smoothStep(x: Double): Double {
            val t = x.coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }

        fun configOf(site: Site): SiteConfig {
            val genset = site.units.firstOrNull { it.kind == UnitKind.GENSET }
            val ups = site.units.firstOrNull { it.kind == UnitKind.UPS }
            val f = site.facility
            return SiteConfig(
                facilityId = f.id,
                name = f.name,
                totalLoadKw = f.totalLoadKw,
                criticalLoadKw = f.criticalLoadKw,
                gensetKw = genset?.ratedKw ?: 0.0,
                fullLoadLph = genset?.fullLoadLph ?: 0.0,
                tankL = genset?.tankL ?: 0.0,
                fuelL = genset?.fuelL ?: 0.0,
                batteryKwh = ups?.batteryKwh ?: 0.0,
                socPercent = ups?.socPercent ?: 0.0,
                efficiency = ((ups?.efficiencyPercent ?: 94.0) / 100).coerceIn(0.5, 1.0),
                gensetAvailable = genset != null && genset.ratedKw >= f.criticalLoadKw &&
                    f.status != PowerStatus.FAULT && f.status != PowerStatus.SERVICE,
            )
        }
    }
}
