package ua.kpi.tv32.reservecontrol.data.repository

import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.core.error.RetryPolicy
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.data.local.PlanningDao
import ua.kpi.tv32.reservecontrol.data.local.ScheduleWindowEntity
import ua.kpi.tv32.reservecontrol.data.local.WeatherHourEntity
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.DtoMappers
import ua.kpi.tv32.reservecontrol.data.remote.WeatherApi
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.Loaded
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.QueueSchedule
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.domain.model.WeatherHour
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository

/** Мережа → кеш Room → інтерфейс; якщо мережі немає, повертається останній збережений результат. */
class PlanningRepositoryImpl(
    private val api: DispatchApi,
    private val weatherApi: WeatherApi,
    private val dao: PlanningDao,
    private val now: () -> Long = System::currentTimeMillis,
    private val retry: RetryPolicy = RetryPolicy(),
) : PlanningRepository {

    override suspend fun schedule(date: String, onRetry: (RetryInfo) -> Unit): Loaded<DaySchedule> {
        val result = runSafely {
            val dto = retry.execute(onRetry) { api.schedule(date) }
            DaySchedule(date, dto.queues.orEmpty().mapNotNull(DtoMappers::queue), now())
        }
        result.onSuccess { day ->
            dao.replaceSchedule(
                date,
                day.queues.flatMap { q -> q.windows.map { ScheduleWindowEntity(date, q.queue, it.fromH, it.toH, day.fetchedAt) } },
            )
            return Loaded(day, fromCache = false)
        }
        val cached = dao.schedule(date)
        if (cached.isEmpty()) throw result.exceptionOrNull()!!
        val queues = cached.groupBy { it.queue }.map { (queue, rows) -> QueueSchedule(queue, rows.map { OutageWindow(it.fromH, it.toH) }) }
        return Loaded(DaySchedule(date, queues, cached.first().fetchedAt), fromCache = true, error = result.appError?.message)
    }

    override suspend fun weather(): Loaded<WeatherForecast> {
        val cached = dao.weather()
        val fresh = cached.firstOrNull()?.let { now() - it.fetchedAt < WEATHER_TTL_MS } ?: false
        if (fresh) return Loaded(forecast(cached), fromCache = false)
        val result = runSafely {
            val hourly = retry.execute { weatherApi.forecast(CITY.latitude, CITY.longitude) }.hourly
            val time = now()
            hourly?.time.orEmpty().mapIndexedNotNull { i, sec ->
                val temperature = hourly?.temperature?.getOrNull(i) ?: return@mapIndexedNotNull null
                val wind = hourly.wind.getOrNull(i) ?: return@mapIndexedNotNull null
                WeatherHourEntity(sec * 1000, temperature, wind, time)
            }
        }
        result.onSuccess { rows ->
            if (rows.isNotEmpty()) {
                dao.replaceWeather(rows)
                return Loaded(forecast(rows), fromCache = false)
            }
        }
        if (cached.isEmpty()) throw result.exceptionOrNull() ?: IllegalStateException("Сервіс погоди повернув порожній прогноз")
        return Loaded(forecast(cached), fromCache = true, error = result.appError?.message)
    }

    private fun forecast(rows: List<WeatherHourEntity>) =
        WeatherForecast(rows.map { WeatherHour(it.timeMs, it.temperatureC, it.windMs) }, rows.first().fetchedAt)

    private companion object {
        /** Прогноз береться для міста в цілому, без прив'язки до окремих об'єктів. */
        val CITY = GeoPoint(50.45, 30.52)
        const val WEATHER_TTL_MS = 30 * 60_000L
    }
}
