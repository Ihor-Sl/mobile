package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.domain.model.Alarm
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import kotlin.math.abs

/** Перетворює поточний стан об'єкта на перелік порушень відносно порогів користувача. */
object AlarmEvaluator {
    private const val FUEL_CRITICAL_HOURS = 2.0

    fun fuelHours(s: LiveState, c: SiteConfig): Double {
        val load = if (c.gensetKw < c.totalLoadKw) c.criticalLoadKw else c.totalLoadKw
        val rate = FuelModel.consumptionLph(c.fullLoadLph, load, c.gensetKw)
        return if (rate > 0) s.fuelL / rate else 0.0
    }

    fun evaluate(s: LiveState, c: SiteConfig, t: Thresholds): List<Alarm> = buildList {
        val testing = s.outage?.test == true
        when {
            s.stage == AtsStage.BLACKOUT -> add(Alarm("blackout", AlarmLevel.CRITICAL, "Об'єкт знеструмлено"))
            s.stage == AtsStage.START_FAILED -> add(Alarm("start", AlarmLevel.CRITICAL, "ДГУ не прийняв навантаження, працює лише АКБ"))
        }
        if (!s.gridAvailable && !testing) add(Alarm("grid", AlarmLevel.CRITICAL, "Зникла напруга основного вводу"))
        if (s.stage == AtsStage.GRID) {
            val deviation = abs(s.averageVoltage - PhaseMath.NOMINAL_V) / PhaseMath.NOMINAL_V * 100
            if (deviation > t.voltageDeviationPercent) {
                add(Alarm("voltage", AlarmLevel.WARNING, "Відхилення напруги ${deviation.fmt()} %: ${s.averageVoltage.fmt(0)} В"))
            }
        }
        // Під час розгону й накиду навантаження несиметрія не оцінюється
        if (s.stage.source != SupplySource.NONE && s.stageTime > 3) {
            val k2u = PhaseMath.unbalancePercent(s.voltages)
            if (k2u > t.unbalancePercent) add(Alarm("unbalance", AlarmLevel.WARNING, "Несиметрія напруг K2U = ${k2u.fixed(1)} %"))
        }
        if (c.batteryKwh > 0) {
            when {
                s.socPercent <= t.batteryCriticalPercent -> add(Alarm("soc", AlarmLevel.CRITICAL, "Заряд АКБ ${s.socPercent.fmt(0)} %"))
                s.socPercent <= t.batteryWarnPercent -> add(Alarm("soc", AlarmLevel.WARNING, "Низький заряд АКБ: ${s.socPercent.fmt(0)} %"))
            }
            if (s.batteryTempC > t.batteryTempC) add(Alarm("temp", AlarmLevel.WARNING, "Перегрів АКБ: ${s.batteryTempC.fmt()} °C"))
        }
        if (c.gensetKw > 0) {
            val hours = fuelHours(s, c)
            when {
                hours < FUEL_CRITICAL_HOURS -> add(Alarm("fuel", AlarmLevel.CRITICAL, "Палива лишилось на ${hours.fmt()} год"))
                hours < t.fuelWarnHours -> add(Alarm("fuel", AlarmLevel.WARNING, "Запас палива на ${hours.fmt()} год"))
            }
        }
    }

    /** Загальний стан об'єкта — найвищий рівень серед порушень. */
    fun overall(alarms: List<Alarm>): AlarmLevel = alarms.maxOfOrNull { it.level } ?: AlarmLevel.NORMAL
}
