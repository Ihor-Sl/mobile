package com.example.myapplication.pw26.domain

import kotlin.math.max

data class CpuSample(val processCpuMs: Long, val elapsedMs: Long, val cores: Int, val threads: Int)

data class MemorySample(
    val totalBytes: Long,
    val availableBytes: Long,
    val thresholdBytes: Long,
    val lowMemory: Boolean,
    val heapUsedBytes: Long,
    val heapMaxBytes: Long,
) {
    val usedPercent: Double get() = ResourceMath.percent(totalBytes - availableBytes, totalBytes)
    val heapPercent: Double get() = ResourceMath.percent(heapUsedBytes, heapMaxBytes)
}

data class BatterySample(
    val levelPercent: Int,
    val charging: Boolean,
    val plugged: String,
    val temperatureC: Double,
    val voltageV: Double,
    val currentMa: Double?,
    val health: String,
)

data class NetworkSample(val timeMs: Long, val totalRx: Long, val totalTx: Long, val appRx: Long, val appTx: Long, val transport: String, val metered: Boolean)

data class StorageSample(val totalBytes: Long, val freeBytes: Long, val appBytes: Map<String, Long>) {
    val usedPercent: Double get() = ResourceMath.percent(totalBytes - freeBytes, totalBytes)
    val appTotal: Long get() = appBytes.values.sum()
}

enum class Level { OK, WARN, CRITICAL }

/**
 * Обчислення показників за двома послідовними вимірюваннями. Без Android — перевіряється модульними тестами.
 */
object ResourceMath {
    /** Мінімальний заряд, з якого вмикається режим енергозбереження моніторингу. */
    const val SAVER_LEVEL = 20
    const val SAVER_FACTOR = 3

    /**
     * Завантаження CPU процесом: приріст процесорного часу / (приріст реального часу × кількість ядер).
     * Android 8+ не дає застосункам читати /proc/stat усієї системи, тому вимірюється власний процес.
     */
    fun cpuPercent(prev: CpuSample, cur: CpuSample): Double {
        val dt = cur.elapsedMs - prev.elapsedMs
        if (dt <= 0 || cur.cores <= 0) return 0.0
        val busy = (cur.processCpuMs - prev.processCpuMs).coerceAtLeast(0)
        return (busy.toDouble() / (dt * cur.cores) * 100).coerceIn(0.0, 100.0)
    }

    /** Швидкість у байтах за секунду; від'ємний приріст (лічильник скинуто після перезапуску мережі) дає 0. */
    fun rate(prev: Long, cur: Long, dtMs: Long): Double =
        if (dtMs <= 0 || cur < prev) 0.0 else (cur - prev) * 1000.0 / dtMs

    fun percent(part: Long, total: Long): Double = if (total <= 0) 0.0 else (part.toDouble() / total * 100).coerceIn(0.0, 100.0)

    fun level(percent: Double, warn: Int, critical: Int = max(warn + 15, 95).coerceAtMost(100)): Level = when {
        percent >= critical -> Level.CRITICAL
        percent >= warn -> Level.WARN
        else -> Level.OK
    }

    /** Для батареї небезпечним є низький заряд, тому шкала обернена. */
    fun batteryLevel(percent: Int, charging: Boolean): Level = when {
        charging -> Level.OK
        percent <= 10 -> Level.CRITICAL
        percent <= SAVER_LEVEL -> Level.WARN
        else -> Level.OK
    }

    /** Адаптивний режим: при низькому заряді без живлення від мережі опитування рідшає втричі. */
    fun saverActive(battery: BatterySample?, enabled: Boolean): Boolean =
        enabled && battery != null && !battery.charging && battery.levelPercent <= SAVER_LEVEL

    fun effectivePeriod(baseMs: Long, saver: Boolean): Long = if (saver) baseMs * SAVER_FACTOR else baseMs

    /** Додавання точки в історію фіксованої довжини для графіків. */
    fun <T> append(history: List<T>, value: T, size: Int = HISTORY): List<T> = (history + value).takeLast(size)

    const val HISTORY = 60
}
