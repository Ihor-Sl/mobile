package ua.kpi.tv32.reservecontrol.domain.calc

import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText

/** Погодинний облік: енергія від кожного джерела за годину, кВт·год. */
data class EnergyHour(val timeMs: Long, val gridKwh: Double, val gensetKwh: Double, val upsKwh: Double) {
    val total: Double get() = gridKwh + gensetKwh + upsKwh
}

/** Інтервал відображення та розмір стовпчика в годинах. */
enum class EnergyInterval(val label: String, val hours: Int, val bucketHours: Int) {
    DAY("Доба", 24, 1),
    WEEK("Тиждень", 168, 6),
    MONTH("Місяць", 720, 24),
}

data class EnergyBucket(val label: String, val startMs: Long, val grid: Double, val genset: Double, val ups: Double) {
    val total: Double get() = grid + genset + ups
}

data class EnergyStats(
    val total: Double,
    val average: Double,
    val peak: Double,
    val peakLabel: String,
    val reserveShare: Double,
    val gridKwh: Double,
    val gensetKwh: Double,
    val upsKwh: Double,
)

/** Підготовка даних енергоспоживання до графіків: агрегування, тренд і показники. */
object EnergyMath {
    const val TREND_WINDOW = 3

    /** Групування від кінця ряду, щоб останній стовпчик завжди охоплював повний інтервал. */
    fun buckets(hours: List<EnergyHour>, interval: EnergyInterval, now: Long): List<EnergyBucket> {
        val end = TimeText.startOfHour(now) + HOUR_MS
        val start = end - interval.hours * HOUR_MS
        val count = interval.hours / interval.bucketHours
        val size = interval.bucketHours * HOUR_MS
        val groups = hours.filter { it.timeMs in start until end }.groupBy { ((it.timeMs - start) / size).toInt() }
        return (0 until count).map { i ->
            val items = groups[i].orEmpty()
            val bucketStart = start + i * size
            EnergyBucket(
                label = if (interval == EnergyInterval.DAY) TimeText.time(bucketStart) else TimeText.dayMonth(bucketStart),
                startMs = bucketStart,
                grid = items.sumOf { it.gridKwh },
                genset = items.sumOf { it.gensetKwh },
                ups = items.sumOf { it.upsKwh },
            )
        }
    }

    /** Ковзне середнє — лінія тренду. */
    fun movingAverage(values: List<Double>, window: Int = TREND_WINDOW): List<Double> =
        values.indices.map { i -> values.subList((i - window + 1).coerceAtLeast(0), i + 1).average() }

    fun stats(buckets: List<EnergyBucket>): EnergyStats? {
        val total = buckets.sumOf { it.total }
        if (total <= 0) return null
        val peak = buckets.maxBy { it.total }
        val genset = buckets.sumOf { it.genset }
        val ups = buckets.sumOf { it.ups }
        return EnergyStats(
            total = total,
            average = total / buckets.size,
            peak = peak.total,
            peakLabel = peak.label,
            reserveShare = (genset + ups) / total * 100,
            gridKwh = buckets.sumOf { it.grid },
            gensetKwh = genset,
            upsKwh = ups,
        )
    }
}
