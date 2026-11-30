package ua.kpi.tv32.reservecontrol.domain.sensor

import kotlin.math.abs
import kotlin.math.sqrt

/** Обробка сенсорних даних без залежності від Android: модуль вектора, перевірка, згладжування, пороги. */
object SensorRules {
    const val GRAVITY = 9.80665
    const val WARNING_RATIO = 0.85
    const val SMOOTHING = 0.3
    private const val MIN_DIVISOR = 0.01
    private const val MAX_LOAD = 999.0

    /** Вібрація — відхилення модуля прискорення від g: у стані спокою вона дорівнює нулю. */
    fun valueOf(channel: SensorChannel, x: Double, y: Double = 0.0, z: Double = 0.0): Double {
        val magnitude = sqrt(x * x + y * y + z * z)
        return when (channel) {
            SensorChannel.VIBRATION -> abs(magnitude - GRAVITY)
            SensorChannel.ROTATION, SensorChannel.MAGNETIC -> magnitude
            else -> x
        }
    }

    /** Відкидає NaN, нескінченність і фізично неможливі значення. */
    fun isValid(channel: SensorChannel, value: Double): Boolean = value.isFinite() && value in channel.validRange

    /** Експоненційне згладжування: α · вимірювання + (1 − α) · попереднє. */
    fun smooth(previous: Double?, value: Double, alpha: Double = SMOOTHING): Double =
        previous?.let { alpha * value + (1 - alpha) * it } ?: value

    /** Відсоток порогу: 100 % і більше — тривога; для «тривоги нижче порогу» відношення обернене. */
    fun loadPercent(channel: SensorChannel, value: Double, threshold: Double): Double =
        if (channel.alarmAbove) value / threshold * 100
        else (threshold / value.coerceAtLeast(MIN_DIVISOR) * 100).coerceAtMost(MAX_LOAD)

    fun level(channel: SensorChannel, value: Double?, threshold: Double): SensorLevel {
        if (value == null) return SensorLevel.UNKNOWN
        val load = loadPercent(channel, value, threshold)
        return when {
            load >= 100 -> SensorLevel.ALARM
            load >= WARNING_RATIO * 100 -> SensorLevel.WARNING
            else -> SensorLevel.NORMAL
        }
    }
}

/** Статистика каналу, що накопичується з потоку вимірювань. */
data class ChannelStats(
    val last: Double? = null,
    val min: Double? = null,
    val max: Double? = null,
    val count: Int = 0,
    val rejected: Int = 0,
    val history: List<Double> = emptyList(),
) {
    fun accept(sample: SensorSample): ChannelStats {
        if (!SensorRules.isValid(sample.channel, sample.value)) return copy(rejected = rejected + 1)
        val value = if (sample.channel.smoothed) SensorRules.smooth(last, sample.value) else sample.value
        return copy(
            last = value,
            min = min?.coerceAtMost(value) ?: value,
            max = max?.coerceAtLeast(value) ?: value,
            count = count + 1,
            history = (history + value).takeLast(HISTORY),
        )
    }

    companion object {
        const val HISTORY = 60
    }
}
