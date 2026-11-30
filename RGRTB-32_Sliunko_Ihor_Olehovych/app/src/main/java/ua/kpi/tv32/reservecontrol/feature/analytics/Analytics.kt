package ua.kpi.tv32.reservecontrol.feature.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.grouped
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyBucket
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyInterval
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyMath
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyStats
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.JournalStats
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.calc.TimeBucket
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LineSeries
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.ShareChart
import ua.kpi.tv32.reservecontrol.ui.components.StackSeries
import ua.kpi.tv32.reservecontrol.ui.components.StackedBarChart
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.theme.color

data class AnalyticsUiState(
    val loading: Boolean = true,
    val sites: List<Site> = emptyList(),
    val siteId: String? = null,
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val stats: JournalStats? = null,
    val buckets: List<TimeBucket> = emptyList(),
    val availability: Double = 100.0,
    val interval: EnergyInterval = EnergyInterval.WEEK,
    val energy: List<EnergyBucket> = emptyList(),
    val trend: List<Double> = emptyList(),
    val energyStats: EnergyStats? = null,
)

/** Аналітика журналу відключень та енергоспоживання за даними телеметрії. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(
    sites: SiteRepository,
    journal: JournalRepository,
    telemetry: TelemetryRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val siteId = MutableStateFlow<String?>(null)
    private val preset = MutableStateFlow(PeriodPreset.MONTH)
    private val interval = MutableStateFlow(EnergyInterval.WEEK)

    private val energy = combine(siteId, interval) { id, i -> id to i }.flatMapLatest { (id, i) ->
        telemetry.energy(id, now() - (i.hours + 1) * HOUR_MS)
    }

    val state: StateFlow<AnalyticsUiState> = combine(
        combine(sites.sites, siteId) { list, id -> list to id },
        combine(journal.events, preset) { events, p -> events to p },
        combine(energy, interval) { hours, i -> hours to i },
    ) { (list, id), (events, p), (hours, i) ->
        val period = JournalAnalytics.range(p, now(), events)
        val selected = events.filter { (id == null || it.facilityId == id) && it.startedAt in period }
        val buckets = EnergyMath.buckets(hours, i, now())
        AnalyticsUiState(
            loading = false,
            sites = list,
            siteId = id,
            preset = p,
            stats = JournalAnalytics.stats(selected),
            buckets = JournalAnalytics.buckets(selected, period),
            availability = JournalAnalytics.availability(selected, period, if (id == null) list.size else 1),
            interval = i,
            energy = buckets,
            trend = EnergyMath.movingAverage(buckets.map { it.total }),
            energyStats = EnergyMath.stats(buckets),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalyticsUiState())

    fun setSite(id: String?) { siteId.value = id }
    fun setPreset(value: PeriodPreset) { preset.value = value }
    fun setInterval(value: EnergyInterval) { interval.value = value }
}

@Composable
fun AnalyticsScreen(
    onBack: () -> Unit,
    viewModel: AnalyticsViewModel = containerViewModel { AnalyticsViewModel(it.sites, it.journal, it.telemetry) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    AppScreen(title = "Аналітика", onBack = onBack) {
        if (state.loading) {
            LoadingBox()
            return@AppScreen
        }
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(tab) {
                listOf("Відключення", "Енергія").forEachIndexed { i, title ->
                    Tab(tab == i, { tab = i }, text = { Text(title) }, modifier = Modifier.testTag("analytics_tab_$i"))
                }
            }
            val options: List<Site?> = listOf<Site?>(null) + state.sites
            val picker: @Composable () -> Unit = {
                DropdownField(
                    "Об'єкт",
                    options,
                    options.firstOrNull { it?.id == state.siteId },
                    { it?.facility?.name ?: "Усі об'єкти" },
                    { viewModel.setSite(it?.id) },
                )
            }
            if (tab == 0) OutagesTab(state, viewModel, picker) else EnergyTab(state, viewModel, picker)
        }
    }
}

@Composable
private fun OutagesTab(state: AnalyticsUiState, viewModel: AnalyticsViewModel, picker: @Composable () -> Unit) {
    val s = state.stats ?: return
    val fuelColor = MaterialTheme.colorScheme.error.toArgb()
    AdaptivePanels(
        main = {
            picker()
            ChipGroup(PeriodPreset.entries, { it == state.preset }, { it.label }, viewModel::setPreset)
            SectionCard(
                title = if (state.buckets.size > 1 && state.preset == PeriodPreset.QUARTER) "Години від резерву по тижнях" else "Години від резерву та паливо"
            ) {
                StackedBarChart(
                    labels = state.buckets.map { it.label },
                    stacks = JournalAnalytics.SOURCES.map { src -> StackSeries(src.label, src.color().toArgb(), state.buckets.map { it.hours[src] ?: 0.0 }) },
                    line = LineSeries("Паливо, л", fuelColor, state.buckets.map { it.fuelL }, rightAxis = true),
                    describe = { i -> state.buckets.getOrNull(i)?.let { "${it.label}: ${it.totalHours.fixed(1)} год\nподій ${it.count}, паливо ${it.fuelL.fixed(0)} л" }.orEmpty() },
                    modifier = Modifier.testTag("outage_chart"),
                )
            }
        },
        side = {
            SectionCard(title = "Показники періоду") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Відключень", "${s.count}", Modifier.weight(1f))
                    MetricTile(
                        "Доступність мережі",
                        "${state.availability.fixed(2)} %",
                        Modifier.weight(1f),
                        if (state.availability >= 95) Tone.GOOD else Tone.WARN,
                    )
                }
                InfoRow("Тривалість", TimeText.hours(s.hours))
                InfoRow("Середня тривалість", "${s.averageMin.fixed(0)} хв")
                InfoRow("Енергія від резерву", "${s.energyKwh.grouped()} кВт·год")
                InfoRow("Витрата палива", "${s.fuelL.fixed(1)} л")
                InfoRow("Збої та затримки", "${s.problems}")
                s.longest?.let { InfoRow("Найдовше", "${TimeText.dateTime(it.startedAt)}, ${TimeText.hours(it.durationMin / 60.0)}") }
            }
            SectionCard(title = "Частка джерел за часом") {
                ShareChart(
                    JournalAnalytics.SOURCES.map { Triple(it.label, s.hoursBySource[it] ?: 0.0, it.color().toArgb()) },
                    "${s.hours.fixed(0)}\nгод",
                )
            }
        },
    )
}

@Composable
private fun EnergyTab(state: AnalyticsUiState, viewModel: AnalyticsViewModel, picker: @Composable () -> Unit) {
    val trendColor = MaterialTheme.colorScheme.tertiary.toArgb()
    AdaptivePanels(
        main = {
            picker()
            ChipGroup(EnergyInterval.entries, { it == state.interval }, { it.label }, viewModel::setInterval)
            SectionCard(title = "Споживання за джерелами, кВт·год") {
                StackedBarChart(
                    labels = state.energy.map { it.label },
                    stacks = listOf(
                        StackSeries("Мережа", SupplySource.GRID.color().toArgb(), state.energy.map { it.grid }),
                        StackSeries("ДГУ", SupplySource.GENSET.color().toArgb(), state.energy.map { it.genset }),
                        StackSeries("АКБ", SupplySource.UPS.color().toArgb(), state.energy.map { it.ups }),
                    ),
                    line = LineSeries("Тренд", trendColor, state.trend),
                    describe = { i -> state.energy.getOrNull(i)?.let { "${it.label}: ${it.total.fmt(0)} кВт·год\nмережа ${it.grid.fmt(0)}, ДГУ ${it.genset.fmt(0)}, АКБ ${it.ups.fmt(0)}" }.orEmpty() },
                    modifier = Modifier.testTag("energy_chart"),
                )
            }
        },
        side = {
            val s = state.energyStats
            if (s == null) {
                Text("Немає телеметрії за вибраний інтервал")
            } else {
                SectionCard(title = "Показники інтервалу") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Усього", "${s.total.grouped()} кВт·год", Modifier.weight(1f))
                        MetricTile(
                            "Від резерву",
                            "${s.reserveShare.fixed(1)} %",
                            Modifier.weight(1f),
                            if (s.reserveShare > 20) Tone.WARN else Tone.GOOD,
                        )
                    }
                    InfoRow("Середнє на стовпчик", "${s.average.grouped()} кВт·год")
                    InfoRow("Пік", "${s.peak.grouped()} кВт·год (${s.peakLabel})")
                }
                SectionCard(title = "Структура живлення") {
                    ShareChart(
                        listOf(
                            Triple("Мережа", s.gridKwh, SupplySource.GRID.color().toArgb()),
                            Triple("ДГУ", s.gensetKwh, SupplySource.GENSET.color().toArgb()),
                            Triple("АКБ", s.upsKwh, SupplySource.UPS.color().toArgb()),
                        ),
                        "${s.total.grouped()}\nкВт·год",
                    )
                }
            }
        },
    )
}
