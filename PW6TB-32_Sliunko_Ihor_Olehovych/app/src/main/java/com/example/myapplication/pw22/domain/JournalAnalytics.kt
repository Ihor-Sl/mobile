package com.example.myapplication.pw22.domain

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Готові періоди аналітики. */
enum class PeriodPreset(val label: String, val days: Long?) {
    WEEK("7 днів", 7),
    MONTH("30 днів", 30),
    QUARTER("90 днів", 90),
    ALL("Усе", null),
    CUSTOM("Свій період", null),
}

enum class JournalSort(val label: String) {
    DATE("Дата"),
    DURATION("Тривалість"),
    ENERGY("Енергія"),
    FUEL("Паливо"),
}

/** Умови вибірки: період (включно), джерела, причини та порядок сортування. */
data class JournalQuery(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val sources: Set<PowerSource> = PowerSource.entries.toSet(),
    val causes: Set<OutageCause> = OutageCause.entries.toSet(),
    val sort: JournalSort = JournalSort.DATE,
    val descending: Boolean = true,
)

data class JournalStats(
    val count: Int,
    val hours: Double,
    val energyKwh: Double,
    val fuelL: Double,
    val averageMin: Double,
    val longest: OutageRecord?,
    val hoursBySource: Map<PowerSource, Double>,
    val problems: Int,
)

/** Стовпчик графіка: доба або тиждень із годинами без мережі за джерелами та витратою палива. */
data class TimeBucket(
    val start: LocalDate,
    val label: String,
    val hours: Map<PowerSource, Double>,
    val fuelL: Double,
    val count: Int,
) {
    val totalHours: Double get() = hours.values.sum()
}

/**
 * Обробка журналу після зчитування з файлу: фільтрація, сортування, підсумки та
 * підготовка рядів для графіка. Функції чисті (без Android), тому повністю покриті модульними тестами.
 */
object JournalAnalytics {
    /** До 45 діб графік будується по днях, довші періоди — по тижнях. */
    const val DAILY_LIMIT = 45
    private val DAY_LABEL = DateTimeFormatter.ofPattern("dd.MM")

    fun range(preset: PeriodPreset, today: LocalDate, records: List<OutageRecord>, custom: Pair<LocalDate, LocalDate>? = null): Pair<LocalDate, LocalDate> =
        when {
            preset == PeriodPreset.CUSTOM && custom != null -> custom
            preset.days != null -> today.minusDays(preset.days - 1) to today
            else -> (records.minOfOrNull { it.date } ?: today) to (records.maxOfOrNull { it.date } ?: today)
        }

    fun filter(records: List<OutageRecord>, q: JournalQuery): List<OutageRecord> {
        val selected = records.filter { r ->
            (q.from == null || !r.date.isBefore(q.from)) &&
                (q.to == null || !r.date.isAfter(q.to)) &&
                r.source in q.sources &&
                r.cause in q.causes
        }
        val comparator: Comparator<OutageRecord> = when (q.sort) {
            JournalSort.DATE -> compareBy { it.startAt }
            JournalSort.DURATION -> compareBy<OutageRecord> { it.durationMin }.thenBy { it.startAt }
            JournalSort.ENERGY -> compareBy<OutageRecord> { it.energyKwh }.thenBy { it.startAt }
            JournalSort.FUEL -> compareBy<OutageRecord> { it.fuelL }.thenBy { it.startAt }
        }
        return selected.sortedWith(if (q.descending) comparator.reversed() else comparator)
    }

    fun stats(records: List<OutageRecord>): JournalStats {
        val minutes = records.sumOf { it.durationMin }
        return JournalStats(
            count = records.size,
            hours = minutes / 60.0,
            energyKwh = records.sumOf { it.energyKwh },
            fuelL = records.sumOf { it.fuelL },
            averageMin = if (records.isEmpty()) 0.0 else minutes.toDouble() / records.size,
            longest = records.maxByOrNull { it.durationMin },
            hoursBySource = PowerSource.entries.associateWith { s -> records.filter { it.source == s }.sumOf { it.durationMin } / 60.0 },
            problems = records.count { it.status != OutageStatus.OK },
        )
    }

    /**
     * Години без мережі по днях (або тижнях) за період [from]…[to], включно з днями без відключень.
     * Відключення через північ ділиться між двома добами пропорційно тривалості.
     */
    fun buckets(records: List<OutageRecord>, from: LocalDate, to: LocalDate): List<TimeBucket> {
        val days = ChronoUnit.DAYS.between(from, to) + 1
        val weekly = days > DAILY_LIMIT
        fun keyOf(d: LocalDate) = if (weekly) d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else d
        val minutes = mutableMapOf<LocalDate, MutableMap<PowerSource, Int>>()
        val fuel = mutableMapOf<LocalDate, Double>()
        val count = mutableMapOf<LocalDate, Int>()
        records.forEach { r ->
            splitByDay(r).forEach { (day, mins) ->
                if (!day.isBefore(from) && !day.isAfter(to)) {
                    val bySource = minutes.getOrPut(keyOf(day)) { mutableMapOf() }
                    bySource[r.source] = (bySource[r.source] ?: 0) + mins
                }
            }
            if (!r.date.isBefore(from) && !r.date.isAfter(to)) {
                fuel[keyOf(r.date)] = (fuel[keyOf(r.date)] ?: 0.0) + r.fuelL
                count[keyOf(r.date)] = (count[keyOf(r.date)] ?: 0) + 1
            }
        }
        val result = mutableListOf<TimeBucket>()
        var cursor = keyOf(from)
        while (!cursor.isAfter(to)) {
            val bySource = minutes[cursor].orEmpty()
            result += TimeBucket(
                start = cursor,
                label = cursor.format(DAY_LABEL),
                hours = PowerSource.entries.associateWith { (bySource[it] ?: 0) / 60.0 },
                fuelL = fuel[cursor] ?: 0.0,
                count = count[cursor] ?: 0,
            )
            cursor = if (weekly) cursor.plusWeeks(1) else cursor.plusDays(1)
        }
        return result
    }

    /** Розподіл тривалості відключення за календарними добами (хвилини). */
    fun splitByDay(r: OutageRecord): List<Pair<LocalDate, Int>> {
        val parts = mutableListOf<Pair<LocalDate, Int>>()
        var cursor: LocalDateTime = r.startAt
        val end = r.endAt
        while (cursor < end) {
            val nextMidnight = cursor.toLocalDate().plusDays(1).atStartOfDay()
            val chunkEnd = if (nextMidnight < end) nextMidnight else end
            parts += cursor.toLocalDate() to ChronoUnit.MINUTES.between(cursor, chunkEnd).toInt()
            cursor = chunkEnd
        }
        return parts
    }
}
