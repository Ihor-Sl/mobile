package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.Site
import kotlin.math.ceil

/** Оцінка готовності резерву об'єкта. */
data class ReserveAssessment(
    val loadKw: Double,
    /** ДГУ не несе повне навантаження, тому некритичні споживачі відключаються. */
    val shedding: Boolean,
    val batteryHours: Double,
    val gensetHours: Double,
    val requiredHours: Double,
    val fuelRateLph: Double,
    val fuelToAddL: Double,
    val readiness: Readiness,
    val recommendations: List<String>,
) {
    val totalHours: Double get() = batteryHours + gensetHours
}

/** Зведення готовності по всіх об'єктах. */
data class ReadinessSummary(val ready: Int = 0, val limited: Int = 0, val critical: Int = 0) {
    val total: Int get() = ready + limited + critical
}

object ReserveAssessor {
    /** Частка нормативу, від якої готовність вважається обмеженою, а не критичною. */
    private const val LIMITED_SHARE = 0.5

    fun input(site: Site, loadKw: Double, temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE): AutonomyInput {
        val gensetWorks = site.facility.status != PowerStatus.FAULT && site.facility.status != PowerStatus.SERVICE
        return AutonomyInput(
            loadKw = loadKw.coerceAtLeast(0.1),
            batteryKwh = site.ups?.batteryKwh ?: 0.0,
            socPercent = site.ups?.socPercent ?: 0.0,
            efficiencyPercent = site.ups?.efficiencyPercent ?: 100.0,
            gensetKw = if (gensetWorks) site.gensetKw else 0.0,
            fuelL = site.genset?.fuelL ?: 0.0,
            fullLoadLph = site.genset?.fullLoadLph ?: 0.0,
            temperatureC = temperatureC,
            targetHours = site.facility.category.requiredHours,
        )
    }

    /** ДГУ, слабший за повне навантаження, але достатній для критичного, працює зі скиданням навантаження. */
    fun needsShedding(site: Site): Boolean =
        site.gensetKw > 0 && site.gensetKw < site.facility.totalLoadKw && site.gensetKw >= site.facility.criticalLoadKw

    fun assess(site: Site, criticalOnly: Boolean = false, temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE): ReserveAssessment {
        val f = site.facility
        val shedding = !criticalOnly && needsShedding(site)
        val load = if (criticalOnly || shedding) f.criticalLoadKw else f.totalLoadKw
        val r = AutonomyCalculator.calculate(input(site, load, temperatureC))
        val required = f.category.requiredHours
        val readiness = when {
            f.status == PowerStatus.FAULT -> Readiness.CRITICAL
            r.totalHours >= required -> Readiness.READY
            r.totalHours >= required * LIMITED_SHARE -> Readiness.LIMITED
            else -> Readiness.CRITICAL
        }
        val freeTank = site.genset?.let { (it.tankL - it.fuelL).coerceAtLeast(0.0) } ?: 0.0
        val needed = r.fuelShortageL ?: 0.0
        val toAdd = needed.coerceAtMost(freeTank)
        val recommendations = buildList {
            if (f.status == PowerStatus.FAULT) add("Усунути несправність: ДГУ або АВР не готові до роботи.")
            if (f.status == PowerStatus.SERVICE) add("Завершити ТО: до того часу резерв тримається лише на АКБ.")
            if (shedding) add(
                "ДГУ ${site.gensetKw.fmt()} кВт не несе повне навантаження ${f.totalLoadKw.fmt()} кВт: живляться лише критичні споживачі."
            )
            if (site.genset == null && readiness != Readiness.READY) add(
                "Встановити ДГУ: самих АКБ недостатньо для нормативу ${required.fmt()} год."
            )
            if (toAdd > 0) add("Долити ${ceil(toAdd).fmt(0)} л палива.")
            if (needed > freeTank && site.genset != null) add(
                "Бак замалий для нормативу: передбачити підвезення ще ${ceil(needed - freeTank).fmt(0)} л."
            )
            if (site.ups != null && site.ups!!.socPercent < 50) add(
                "Заряд АКБ ${site.ups!!.socPercent.fmt(0)} %: перевірити зарядний пристрій."
            )
            if (isEmpty()) add("Резерв відповідає нормативу. Планове випробування АВР щотижня.")
        }
        return ReserveAssessment(
            loadKw = load,
            shedding = shedding,
            batteryHours = r.batteryHours,
            gensetHours = r.gensetHours,
            requiredHours = required,
            fuelRateLph = r.fuelRateLph,
            fuelToAddL = toAdd,
            readiness = readiness,
            recommendations = recommendations,
        )
    }

    fun summarize(items: List<ReserveAssessment>) = ReadinessSummary(
        ready = items.count { it.readiness == Readiness.READY },
        limited = items.count { it.readiness == Readiness.LIMITED },
        critical = items.count { it.readiness == Readiness.CRITICAL },
    )
}
