package ua.kpi.tv32.reservecontrol.domain.model

/** Вікно планового відключення в годинах доби. */
data class OutageWindow(val fromH: Int, val toH: Int) {
    val hours: Int get() = toH - fromH
}

/** Графік відключень однієї черги на добу. */
data class QueueSchedule(val queue: String, val windows: List<OutageWindow>)

data class DaySchedule(val date: String, val queues: List<QueueSchedule>, val fetchedAt: Long)

/** Прогноз погоди на годину: температура впливає на ємність АКБ, вітер — на ризик аварій мережі. */
data class WeatherHour(val timeMs: Long, val temperatureC: Double, val windMs: Double)

data class WeatherForecast(val hours: List<WeatherHour>, val fetchedAt: Long) {
    fun at(timeMs: Long): WeatherHour? = hours.minByOrNull { kotlin.math.abs(it.timeMs - timeMs) }

    /** Найнижча температура в найближчу добу — найгірший випадок для акумуляторів. */
    fun minTemperature(from: Long, hoursAhead: Int = 24): Double? =
        hours.filter { it.timeMs in from..(from + hoursAhead * 3_600_000L) }.minOfOrNull { it.temperatureC }

    fun maxWind(from: Long, hoursAhead: Int = 24): Double? =
        hours.filter { it.timeMs in from..(from + hoursAhead * 3_600_000L) }.maxOfOrNull { it.windMs }
}

/** Дані з мережі або кеша: [fromCache] означає, що сервер недоступний і показано збережене. */
data class Loaded<T>(val data: T, val fromCache: Boolean, val error: String? = null)
