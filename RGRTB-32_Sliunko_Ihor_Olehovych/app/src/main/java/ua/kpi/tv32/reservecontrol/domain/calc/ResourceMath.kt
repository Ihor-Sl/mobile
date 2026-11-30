package ua.kpi.tv32.reservecontrol.domain.calc

import kotlin.math.max

data class CpuSample(val processCpuMs: Long, val elapsedMs: Long, val cores: Int, val threads: Int)

data class MemorySample(val totalBytes: Long, val availableBytes: Long, val heapUsedBytes: Long, val heapMaxBytes: Long) {
    val usedPercent: Double get() = ResourceMath.percent(totalBytes - availableBytes, totalBytes)
    val heapPercent: Double get() = ResourceMath.percent(heapUsedBytes, heapMaxBytes)
}

data class BatterySample(val levelPercent: Int, val charging: Boolean, val temperatureC: Double, val voltageV: Double)

data class NetworkSample(val timeMs: Long, val rx: Long, val tx: Long, val transport: String)

data class StorageSample(val totalBytes: Long, val freeBytes: Long, val appBytes: Map<String, Long>)

enum class ResourceLevel { OK, WARN, CRITICAL }

/** Обчислення показників пристрою за двома послідовними вимірюваннями. */
object ResourceMath {
    const val HISTORY = 60
    private const val SAVER_LEVEL = 20
    private const val SAVER_FACTOR = 3

    /** Частка процесорного часу власного процесу; Android 8+ не відкриває статистику всієї системи. */
    fun cpuPercent(prev: CpuSample, cur: CpuSample): Double {
        val dt = cur.elapsedMs - prev.elapsedMs
        if (dt <= 0 || cur.cores <= 0) return 0.0
        return ((cur.processCpuMs - prev.processCpuMs).coerceAtLeast(0).toDouble() / (dt * cur.cores) * 100).coerceIn(0.0, 100.0)
    }

    /** Байти за секунду; зменшення лічильника (перезапуск мережі) дає 0. */
    fun rate(prev: Long, cur: Long, dtMs: Long): Double = if (dtMs <= 0 || cur < prev) 0.0 else (cur - prev) * 1000.0 / dtMs

    fun percent(part: Long, total: Long): Double = if (total <= 0) 0.0 else (part.toDouble() / total * 100).coerceIn(0.0, 100.0)

    fun level(percent: Double, warn: Int): ResourceLevel = when {
        percent >= max(warn + 15, 95).coerceAtMost(100) -> ResourceLevel.CRITICAL
        percent >= warn -> ResourceLevel.WARN
        else -> ResourceLevel.OK
    }

    fun batteryLevel(percent: Int, charging: Boolean): ResourceLevel = when {
        charging -> ResourceLevel.OK
        percent <= 10 -> ResourceLevel.CRITICAL
        percent <= SAVER_LEVEL -> ResourceLevel.WARN
        else -> ResourceLevel.OK
    }

    /** За низького заряду опитування рідшає втричі. */
    fun period(baseMs: Long, saver: Boolean, battery: BatterySample?): Long =
        if (saver && battery != null && !battery.charging && battery.levelPercent <= SAVER_LEVEL) baseMs * SAVER_FACTOR else baseMs

    fun append(history: List<Double>, value: Double): List<Double> = (history + value).takeLast(HISTORY)
}
