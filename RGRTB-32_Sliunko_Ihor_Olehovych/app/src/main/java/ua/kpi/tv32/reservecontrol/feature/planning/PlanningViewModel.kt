package ua.kpi.tv32.reservecontrol.feature.planning

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.BatteryModel
import ua.kpi.tv32.reservecontrol.domain.calc.Coverage
import ua.kpi.tv32.reservecontrol.domain.calc.OutagePlanner
import ua.kpi.tv32.reservecontrol.domain.calc.PlanSummary
import ua.kpi.tv32.reservecontrol.domain.calc.SiteForecast
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

enum class PlanDay(val label: String, val offset: Int) {
    TODAY("Сьогодні", 0),
    TOMORROW("Завтра", 1),
}

data class PlanningUiState(
    val loading: Boolean = true,
    val day: PlanDay = PlanDay.TODAY,
    val date: Long = 0,
    val plan: List<SiteForecast> = emptyList(),
    val summary: PlanSummary = PlanSummary(),
    val filter: Coverage? = null,
    val temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE,
    val useWeather: Boolean = true,
    val weather: WeatherForecast? = null,
    val weatherNote: String? = null,
    val retry: String? = null,
    val error: AppError? = null,
    /** Показано збережений графік, бо сервер недоступний. */
    val cachedAt: Long? = null,
    val currentHour: Int? = null,
)

/** Графік відключень, прогноз погоди та перевірка, чи вистачить резерву. */
class PlanningViewModel(
    sites: SiteRepository,
    private val planning: PlanningRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {

    private data class Inputs(
        val day: PlanDay = PlanDay.TODAY,
        val schedule: DaySchedule? = null,
        val weather: WeatherForecast? = null,
        val useWeather: Boolean = true,
        val filter: Coverage? = null,
        val loading: Boolean = true,
        val retry: String? = null,
        val error: AppError? = null,
        val weatherNote: String? = null,
        val cachedAt: Long? = null,
    )

    private val inputs = MutableStateFlow(Inputs())
    private var job: Job? = null

    val state: StateFlow<PlanningUiState> = combine(sites.sites, inputs) { list, i ->
        val date = TimeText.addDays(now(), i.day.offset)
        val temperature = if (i.useWeather) i.weather?.minTemperature(
            TimeText.startOfDay(date),
            30,
        ) ?: BatteryModel.NOMINAL_TEMPERATURE else BatteryModel.NOMINAL_TEMPERATURE
        val plan = i.schedule?.let { OutagePlanner.plan(list, it, temperature) }.orEmpty()
        PlanningUiState(
            loading = i.loading,
            day = i.day,
            date = date,
            plan = plan.filter { i.filter == null || it.coverage == i.filter },
            summary = OutagePlanner.summarize(plan),
            filter = i.filter,
            temperatureC = temperature,
            useWeather = i.useWeather,
            weather = i.weather,
            weatherNote = i.weatherNote,
            retry = i.retry,
            error = i.error,
            cachedAt = i.cachedAt,
            currentHour = if (i.day == PlanDay.TODAY) TimeText.hourOfDay(now()) else null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanningUiState())

    init {
        refresh()
    }

    fun setDay(day: PlanDay) {
        inputs.update { it.copy(day = day, schedule = null) }
        refresh()
    }

    fun setFilter(value: Coverage) = inputs.update { it.copy(filter = if (it.filter == value) null else value) }

    fun setUseWeather(value: Boolean) = inputs.update { it.copy(useWeather = value) }

    fun refresh() {
        job?.cancel()
        job = viewModelScope.launch {
            inputs.update { it.copy(loading = true, error = null, retry = null) }
            val date = TimeText.isoDate(TimeText.addDays(now(), inputs.value.day.offset))
            launch { loadWeather() }
            val result = runSafely {
                planning.schedule(date) { r -> inputs.update { it.copy(retry = "${r.error.title}: спроба ${r.attempt} з ${r.maxAttempts}, повтор через ${r.delayMs / 1000} с") } }
            }
            val loaded = result.getOrNull()
            inputs.update {
                it.copy(
                    loading = false,
                    retry = null,
                    schedule = loaded?.data ?: it.schedule,
                    error = result.appError,
                    cachedAt = loaded?.takeIf { l -> l.fromCache }?.data?.fetchedAt,
                )
            }
        }
    }

    private suspend fun loadWeather() {
        val result = runSafely { planning.weather() }
        val loaded = result.getOrNull()
        inputs.update {
            it.copy(
                weather = loaded?.data ?: it.weather,
                weatherNote = result.appError?.let { e -> "Прогноз погоди недоступний: ${e.message}" } ?: loaded?.takeIf { l -> l.fromCache }?.let { "Збережений прогноз погоди" },
            )
        }
    }
}
