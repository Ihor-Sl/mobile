package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.Site
import java.text.Collator
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class SiteSort(val label: String) {
    NAME("Назва"),
    AUTONOMY("Автономність"),
    POWER("Потужність"),
    DISTANCE("Відстань"),
    UPDATED("Оновлення"),
}

/** Фільтри поєднуються через «І», значення всередині одного фільтра — через «АБО». */
data class SiteQuery(
    val text: String = "",
    val types: Set<FacilityType> = emptySet(),
    val statuses: Set<PowerStatus> = emptySet(),
    val readiness: Set<Readiness> = emptySet(),
    val sort: SiteSort = SiteSort.NAME,
    val descending: Boolean = false,
) {
    val activeFilters: Int get() = listOf(types.isNotEmpty(), statuses.isNotEmpty(), readiness.isNotEmpty()).count { it }
}

/** Рядок реєстру: об'єкт, оцінка резерву та відстань до користувача. */
data class SiteItem(val site: Site, val assessment: ReserveAssessment, val distanceKm: Double? = null) {
    val facility: Facility get() = site.facility
}

object SiteFilter {
    private const val EARTH_RADIUS_KM = 6371.0

    fun items(
        sites: List<Site>,
        origin: GeoPoint?,
        temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE,
    ): List<SiteItem> = sites.map { s ->
        SiteItem(s, ReserveAssessor.assess(s, temperatureC = temperatureC), origin?.let { distanceKm(it, s.facility.location) })
    }

    fun apply(items: List<SiteItem>, q: SiteQuery): List<SiteItem> {
        val needle = q.text.trim().lowercase()
        val filtered = items.filter { i ->
            val f = i.facility
            (needle.isEmpty() || f.name.lowercase().contains(needle) || f.address.lowercase().contains(needle) ||
                i.site.units.any { it.inventory.lowercase().contains(needle) }) &&
                (q.types.isEmpty() || f.type in q.types) &&
                (q.statuses.isEmpty() || f.status in q.statuses) &&
                (q.readiness.isEmpty() || i.assessment.readiness in q.readiness)
        }
        // Collator враховує український алфавіт (є, і, ї, ґ) на відміну від порівняння кодів символів
        val collator = Collator.getInstance(Locale.forLanguageTag("uk"))
        val comparator: Comparator<SiteItem> = when (q.sort) {
            SiteSort.NAME -> compareBy(collator) { it.facility.name }
            SiteSort.AUTONOMY -> compareBy { it.assessment.totalHours }
            SiteSort.POWER -> compareBy { it.facility.totalLoadKw }
            SiteSort.DISTANCE -> compareBy { it.distanceKm ?: Double.MAX_VALUE }
            SiteSort.UPDATED -> compareBy { it.facility.updatedAt }
        }
        val ordered = if (q.descending) comparator.reversed() else comparator
        return filtered.sortedWith(ordered.thenBy { it.facility.id })
    }

    /** Відстань між двома точками за формулою гаверсинуса, км. */
    fun distanceKm(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
