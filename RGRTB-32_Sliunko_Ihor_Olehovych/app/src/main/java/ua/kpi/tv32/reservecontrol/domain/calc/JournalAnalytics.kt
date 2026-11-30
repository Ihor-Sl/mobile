package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.MINUTE_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource

/** Готові періоди аналітики. */
enum class PeriodPreset(val label: String, val days: Int?) {
    WEEK("7 днів", 7),
    MONTH("30 днів", 30),
    QUARTER("90 днів", 90),
    ALL("Усе", null),
}

enum class JournalSort(val label: String) {
    DATE("Дата"),
    DURATION("Тривалість"),
    ENERGY("Енергія"),
    FUEL("Паливо"),
}

/** Умови вибірки; порожня множина означає «без обмеження». */
data class JournalQuery(
    val text: String = "",
    val facilityId: String? = null,
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val sources: Set<SupplySource> = emptySet(),
    val causes: Set<OutageCause> = emptySet(),
    val problemsOnly: Boolean = false,
    val sort: JournalSort = JournalSort.DATE,
    val descending: Boolean = true,
) {
    val activeFilters: Int
        get() = listOf(facilityId != null, sources.isNotEmpty(), causes.isNotEmpty(), problemsOnly).count { it }
}

data class JournalStats(
    val count: Int,
    val hours: Double,
    val energyKwh: Double,
    val fuelL: Double,
    val averageMin: Double,
    val longest: OutageEvent?,
    val hoursBySource: Map<SupplySource, Double>,
    val problems: Int,
)

/** Стовпчик графіка: доба або тиждень. */
data class TimeBucket(
    val start: Long,
    val label: String,
    val hours: Map<SupplySource, Double>,
    val fuelL: Double,
    val count: Int,
) {
    val totalHours: Double get() = hours.values.sum()
}

object JournalAnalytics {
    /** До 45 діб графік будується по днях, довші періоди — по тижнях. */
    const val DAILY_LIMIT = 45
    val SOURCES = listOf(SupplySource.GENSET, SupplySource.UPS, SupplySource.NONE)

    /** Межі періоду [початок першої доби; початок доби після останньої). */
    fun range(preset: PeriodPreset, now: Long, events: List<OutageEvent>): LongRange {
        val today = TimeText.startOfDay(now)
        val end = TimeText.addDays(today, 1)
        val from = when {
            preset.days != null -> TimeText.addDays(today, -(preset.days - 1))
            else -> TimeText.startOfDay(events.minOfOrNull { it.startedAt } ?: now)
        }
        return from until end
    }

    fun filter(events: List<OutageEvent>, q: JournalQuery, now: Long, facilityName: (String) -> String = { it }): List<OutageEvent> {
        val period = range(q.preset, now, events)
        val needle = q.text.trim().lowercase()
        val selected = events.filter { e ->
            e.startedAt in period &&
                (q.facilityId == null || e.facilityId == q.facilityId) &&
                (q.sources.isEmpty() || e.source in q.sources) &&
                (q.causes.isEmpty() || e.cause in q.causes) &&
                (!q.problemsOnly || e.status != OutageStatus.OK) &&
                (needle.isEmpty() || e.note.lowercase().contains(needle) || facilityName(e.facilityId).lowercase().contains(needle))
        }
        val comparator: Comparator<OutageEvent> = when (q.sort) {
            JournalSort.DATE -> compareBy { it.startedAt }
            JournalSort.DURATION -> compareBy<OutageEvent> { it.durationMin }.thenBy { it.startedAt }
            JournalSort.ENERGY -> compareBy<OutageEvent> { it.energyKwh }.thenBy { it.startedAt }
            JournalSort.FUEL -> compareBy<OutageEvent> { it.fuelL }.thenBy { it.startedAt }
        }
        return selected.sortedWith(if (q.descending) comparator.reversed() else comparator)
    }

    fun stats(events: List<OutageEvent>): JournalStats {
        val minutes = events.sumOf { it.durationMin }
        return JournalStats(
            count = events.size,
            hours = minutes / 60.0,
            energyKwh = events.sumOf { it.energyKwh },
            fuelL = events.sumOf { it.fuelL },
            averageMin = if (events.isEmpty()) 0.0 else minutes.toDouble() / events.size,
            longest = events.maxByOrNull { it.durationMin },
            hoursBySource = SOURCES.associateWith { s -> events.filter { it.source == s }.sumOf { it.durationMin } / 60.0 },
            problems = events.count { it.status != OutageStatus.OK },
        )
    }

    /** Години без мережі по днях (або тижнях), включно з днями без відключень. */
    fun buckets(events: List<OutageEvent>, period: LongRange): List<TimeBucket> {
        val from = TimeText.startOfDay(period.first)
        val endExclusive = period.last + 1
        val days = TimeText.daysBetween(from, endExclusive)
        val weekly = days > DAILY_LIMIT
        fun keyOf(ms: Long) = if (weekly) TimeText.startOfWeek(ms) else TimeText.startOfDay(ms)

        val minutes = mutableMapOf<Long, MutableMap<SupplySource, Double>>()
        val fuel = mutableMapOf<Long, Double>()
        val count = mutableMapOf<Long, Int>()
        events.forEach { e ->
            splitByDay(e).forEach { (day, part) ->
                if (day in from until endExclusive) {
                    val bySource = minutes.getOrPut(keyOf(day)) { mutableMapOf() }
                    bySource[e.source] = (bySource[e.source] ?: 0.0) + part
                }
            }
            if (e.startedAt in from until endExclusive) {
                val key = keyOf(e.startedAt)
                fuel[key] = (fuel[key] ?: 0.0) + e.fuelL
                count[key] = (count[key] ?: 0) + 1
            }
        }
        val result = mutableListOf<TimeBucket>()
        var cursor = keyOf(from)
        while (cursor < endExclusive) {
            val bySource = minutes[cursor].orEmpty()
            result += TimeBucket(
                start = cursor,
                label = TimeText.dayMonth(cursor),
                hours = SOURCES.associateWith { (bySource[it] ?: 0.0) / 60 },
                fuelL = fuel[cursor] ?: 0.0,
                count = count[cursor] ?: 0,
            )
            cursor = TimeText.addDays(cursor, if (weekly) 7 else 1)
        }
        return result
    }

    /** Відключення через північ ділиться між добами пропорційно тривалості (хвилини). */
    fun splitByDay(e: OutageEvent): List<Pair<Long, Double>> {
        val parts = mutableListOf<Pair<Long, Double>>()
        var cursor = e.startedAt
        while (cursor < e.endedAt) {
            val day = TimeText.startOfDay(cursor)
            val chunkEnd = minOf(TimeText.addDays(day, 1), e.endedAt)
            parts += day to (chunkEnd - cursor) / MINUTE_MS.toDouble()
            cursor = chunkEnd
        }
        return parts
    }

    /** Частка часу, коли мережа була під напругою, %. */
    fun availability(events: List<OutageEvent>, period: LongRange, facilities: Int): Double {
        val days = (period.last + 1 - period.first) / DAY_MS.toDouble()
        val totalHours = days * 24 * facilities.coerceAtLeast(1)
        val outage = events.filter { it.cause != OutageCause.TEST }.sumOf { it.durationMin } / 60.0
        return if (totalHours <= 0) 100.0 else ((1 - outage / totalHours) * 100).coerceIn(0.0, 100.0)
    }
}
