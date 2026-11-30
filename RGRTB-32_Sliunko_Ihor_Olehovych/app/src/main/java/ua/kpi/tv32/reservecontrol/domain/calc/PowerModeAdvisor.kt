package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.Site
import kotlin.math.min

/** Режим живлення, який порівнюється в калькуляторі. */
enum class PowerMode(val label: String, val transferSeconds: Double) {
    GRID("Мережа", 0.0),
    UPS("ДБЖ / АКБ", 0.005),
    GENSET("ДГУ", 15.0),
    SHEDDING("Скидання навантаження", 2.0),
}

data class ModeReport(
    val mode: PowerMode,
    val capacityKw: Double,
    val requiredKw: Double,
    val coveragePercent: Double,
    val utilizationPercent: Double,
    val level: AlarmLevel,
    val comment: String,
)

/** Оцінка режимів живлення для заданого навантаження об'єкта. */
object PowerModeAdvisor {
    private const val WARNING_UTILIZATION = 80.0

    /** Потужність зовнішнього вводу приймається з запасом 25 % до повного навантаження об'єкта. */
    private const val GRID_MARGIN = 1.25

    fun evaluate(site: Site, loadKw: Double): List<ModeReport> {
        val f = site.facility
        val criticalShare = if (f.totalLoadKw > 0) f.criticalLoadKw / f.totalLoadKw else 1.0
        val criticalKw = loadKw * criticalShare
        return PowerMode.entries.map { mode ->
            when (mode) {
                PowerMode.GRID -> report(mode, f.totalLoadKw * GRID_MARGIN, loadKw, loadKw)
                PowerMode.UPS -> report(mode, site.ups?.ratedKw ?: 0.0, criticalKw, loadKw)
                PowerMode.GENSET -> report(mode, site.gensetKw, loadKw, loadKw)
                PowerMode.SHEDDING -> report(mode, maxOf(site.gensetKw, site.ups?.ratedKw ?: 0.0), criticalKw, loadKw)
            }
        }
    }

    private fun report(mode: PowerMode, capacity: Double, required: Double, load: Double): ModeReport {
        val supplied = min(required, capacity)
        val utilization = if (capacity > 0) required / capacity * 100 else 0.0
        val partial = mode == PowerMode.UPS || mode == PowerMode.SHEDDING
        val level = when {
            capacity <= 0 || required > capacity -> AlarmLevel.CRITICAL
            partial || utilization > WARNING_UTILIZATION -> AlarmLevel.WARNING
            else -> AlarmLevel.NORMAL
        }
        val comment = when {
            capacity <= 0 -> "Джерело не встановлено"
            required > capacity -> "Бракує ${(required - capacity).fmt()} кВт"
            partial -> "Живляться лише критичні споживачі"
            utilization > WARNING_UTILIZATION -> "Запас потужності малий"
            else -> "Запас потужності достатній"
        }
        return ModeReport(mode, capacity, required, if (load > 0) supplied / load * 100 else 100.0, utilization, level, comment)
    }

    fun transferText(seconds: Double): String = when {
        seconds <= 0 -> "без переходу"
        seconds < 0.01 -> "< 10 мс"
        else -> "${seconds.fmt(0)} с"
    }
}
