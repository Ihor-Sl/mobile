package ua.kpi.tv32.reservecontrol.feature.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.BatteryModel
import ua.kpi.tv32.reservecontrol.domain.calc.ReadinessSummary
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessment
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class HomeSite(val site: Site, val assessment: ReserveAssessment, val stage: AtsStage?)

data class WeatherBrief(val now: Double, val min24h: Double, val maxWind: Double, val batteryFactor: Double, val fromCache: Boolean)

data class NextOutage(val queue: String, val window: OutageWindow, val sites: List<String>, val activeNow: Boolean)

data class HomeUiState(
    val loading: Boolean = true,
    val readiness: ReadinessSummary = ReadinessSummary(),
    val bySource: Map<SupplySource, Int> = emptyMap(),
    val onReserve: List<HomeSite> = emptyList(),
    val problems: List<HomeSite> = emptyList(),
    val activeAlerts: Int = 0,
    val weather: WeatherBrief? = null,
    val outages: List<NextOutage> = emptyList(),
    val planningError: String? = null,
)

/** Зведення по всій системі: стан живлення, готовність резерву, погода та найближчі відключення. */
class HomeViewModel(
    sites: SiteRepository,
    telemetry: TelemetryRepository,
    alerts: AlertRepository,
    private val planning: PlanningRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {

    private data class Plan(
        val schedule: DaySchedule? = null,
        val weather: WeatherForecast? = null,
        val weatherCached: Boolean = false,
        val error: String? = null,
    )

    private val plan = MutableStateFlow(Plan())

    // Екран цікавлять лише зміни етапів, а не кожен крок моделі
    private val stages = telemetry.live.map { all -> all.mapValues { it.value.stage } }.distinctUntilChanged()

    val state: StateFlow<HomeUiState> = combine(sites.sites, stages, alerts.activeCount, plan) { list, stageMap, active, p ->
        val items = list.map { HomeSite(it, ReserveAssessor.assess(it), stageMap[it.id]) }
        HomeUiState(
            loading = list.isEmpty(),
            readiness = ReserveAssessor.summarize(items.map { it.assessment }),
            bySource = stageMap.values.groupingBy { it.source }.eachCount(),
            onReserve = items.filter { it.stage != null && it.stage.source != SupplySource.GRID },
            problems = items.filter { it.assessment.readiness == Readiness.CRITICAL }.sortedBy { it.assessment.totalHours },
            activeAlerts = active,
            weather = p.weather?.let { brief(it, p.weatherCached) },
            outages = p.schedule?.let { upcoming(it, list) }.orEmpty(),
            planningError = p.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val schedule = runSafely { planning.schedule(TimeText.isoDate(now())) }
            plan.update { it.copy(schedule = schedule.getOrNull()?.data ?: it.schedule, error = schedule.appError?.message) }
        }
        viewModelScope.launch {
            val weather = runSafely { planning.weather() }.getOrNull() ?: return@launch
            plan.update { it.copy(weather = weather.data, weatherCached = weather.fromCache) }
        }
    }

    private fun brief(w: WeatherForecast, cached: Boolean): WeatherBrief? {
        val time = now()
        val min = w.minTemperature(time) ?: return null
        return WeatherBrief(w.at(time)?.temperatureC ?: min, min, w.maxWind(time) ?: 0.0, BatteryModel.temperatureFactor(min), cached)
    }

    /** Поточні та майбутні відключення сьогодні за чергами, у яких є об'єкти. */
    private fun upcoming(schedule: DaySchedule, sites: List<Site>): List<NextOutage> {
        val hour = TimeText.hourOfDay(now())
        return schedule.queues.flatMap { q ->
            val names = sites.filter { it.facility.queue == q.queue }.map { it.facility.name }
            if (names.isEmpty()) emptyList()
            else q.windows.filter { it.toH > hour }.map { NextOutage(q.queue, it, names, hour >= it.fromH) }
        }.sortedBy { it.window.fromH }.take(MAX_OUTAGES)
    }

    private companion object {
        const val MAX_OUTAGES = 4
    }
}
