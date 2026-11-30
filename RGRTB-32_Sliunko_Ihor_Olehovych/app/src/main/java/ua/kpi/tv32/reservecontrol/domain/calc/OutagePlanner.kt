package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.Site
import kotlin.math.ceil

/** Чи вистачить резерву на графік відключень. */
enum class Coverage(val label: String) {
    SECURED("Забезпечено"),
    AT_RISK("На межі"),
    SHORTAGE("Не вистачить"),
}

data class SiteForecast(
    val site: Site,
    val windows: List<OutageWindow>,
    val loadKw: Double,
    val shedding: Boolean,
    val autonomyH: Double,
    val requiredH: Double,
    val longestH: Int,
    val coverage: Coverage,
    val fuelNeededL: Double,
) {
    val marginH: Double get() = autonomyH - requiredH
}

data class PlanSummary(
    val secured: Int = 0,
    val atRisk: Int = 0,
    val shortage: Int = 0,
    val fuelToDeliverL: Double = 0.0,
    val maxOutageH: Int = 0,
)

object OutagePlanner {
    /** Запас: автономність має перевищувати сумарну тривалість відключень у 1,5 раза. */
    const val SAFETY_FACTOR = 1.5

    fun forecast(site: Site, windows: List<OutageWindow>, temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE): SiteForecast {
        val a = ReserveAssessor.assess(site, temperatureC = temperatureC)
        val required = windows.sumOf { it.hours }.toDouble()
        val coverage = when {
            a.totalHours >= required * SAFETY_FACTOR -> Coverage.SECURED
            a.totalHours >= required -> Coverage.AT_RISK
            else -> Coverage.SHORTAGE
        }
        val freeTank = site.genset?.let { (it.tankL - it.fuelL).coerceAtLeast(0.0) } ?: 0.0
        val needed = ((required * SAFETY_FACTOR - a.totalHours) * a.fuelRateLph).coerceIn(0.0, freeTank)
        return SiteForecast(
            site = site,
            windows = windows.sortedBy { it.fromH },
            loadKw = a.loadKw,
            shedding = a.shedding,
            autonomyH = a.totalHours,
            requiredH = required,
            longestH = windows.maxOfOrNull { it.hours } ?: 0,
            coverage = coverage,
            fuelNeededL = ceil(needed),
        )
    }

    fun plan(sites: List<Site>, schedule: DaySchedule, temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE): List<SiteForecast> {
        val windows = schedule.queues.associate { it.queue to it.windows }
        return sites.map { forecast(it, windows[it.facility.queue].orEmpty(), temperatureC) }
            .sortedWith(compareBy<SiteForecast> { -it.coverage.ordinal }.thenBy { it.marginH })
    }

    fun summarize(plan: List<SiteForecast>) = PlanSummary(
        secured = plan.count { it.coverage == Coverage.SECURED },
        atRisk = plan.count { it.coverage == Coverage.AT_RISK },
        shortage = plan.count { it.coverage == Coverage.SHORTAGE },
        fuelToDeliverL = plan.sumOf { it.fuelNeededL },
        maxOutageH = plan.maxOfOrNull { it.requiredH.toInt() } ?: 0,
    )
}
