package ua.kpi.tv32.reservecontrol.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.formatBytes
import ua.kpi.tv32.reservecontrol.data.device.ResourceSource
import ua.kpi.tv32.reservecontrol.domain.calc.BatterySample
import ua.kpi.tv32.reservecontrol.domain.calc.CpuSample
import ua.kpi.tv32.reservecontrol.domain.calc.MemorySample
import ua.kpi.tv32.reservecontrol.domain.calc.NetworkSample
import ua.kpi.tv32.reservecontrol.domain.calc.ResourceMath
import ua.kpi.tv32.reservecontrol.domain.calc.StorageSample
import ua.kpi.tv32.reservecontrol.domain.model.ResourceSettings
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.SliderRow
import ua.kpi.tv32.reservecontrol.ui.components.Sparkline
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.tone

data class ResourcesUiState(
    val settings: ResourceSettings = ResourceSettings(),
    val cpu: CpuSample? = null,
    val cpuPercent: Double = 0.0,
    val cpuHistory: List<Double> = emptyList(),
    val memory: MemorySample? = null,
    val memoryHistory: List<Double> = emptyList(),
    val battery: BatterySample? = null,
    val network: NetworkSample? = null,
    val rxRate: Double = 0.0,
    val txRate: Double = 0.0,
    val storage: StorageSample? = null,
    val periodMs: Long = 1_000,
)

/** Опитування ресурсів телефона з адаптивним періодом; працює, лише поки екран відкрито. */
@OptIn(ExperimentalCoroutinesApi::class)
class ResourcesViewModel(
    private val source: ResourceSource,
    private val settings: SettingsRepository,
    io: CoroutineDispatcher = Dispatchers.IO,
) : MessageViewModel() {

    val state: StateFlow<ResourcesUiState> = settings.resources.flatMapLatest { s ->
        flow {
            var ui = ResourcesUiState(settings = s)
            while (true) {
                ui = measure(ui)
                emit(ui)
                delay(ui.periodMs)
            }
        }
    }.flowOn(io).stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), ResourcesUiState())

    private fun measure(prev: ResourcesUiState): ResourcesUiState {
        val cpu = source.cpu()
        val memory = source.memory()
        val battery = source.battery()
        val network = source.network()
        val percent = prev.cpu?.let { ResourceMath.cpuPercent(it, cpu) } ?: 0.0
        val dt = prev.network?.let { network.timeMs - it.timeMs } ?: 0
        return prev.copy(
            cpu = cpu,
            cpuPercent = percent,
            cpuHistory = ResourceMath.append(prev.cpuHistory, percent),
            memory = memory,
            memoryHistory = ResourceMath.append(prev.memoryHistory, memory.usedPercent),
            battery = battery,
            network = network,
            rxRate = prev.network?.let { ResourceMath.rate(it.rx, network.rx, dt) } ?: 0.0,
            txRate = prev.network?.let { ResourceMath.rate(it.tx, network.tx, dt) } ?: 0.0,
            storage = source.storage(),
            periodMs = ResourceMath.period(prev.settings.periodMs, prev.settings.saver, battery),
        )
    }

    fun setSettings(value: ResourceSettings) = launchSafely { settings.setResources(value) }
}

@Composable
fun ResourcesScreen(
    onBack: () -> Unit,
    viewModel: ResourcesViewModel = containerViewModel { ResourcesViewModel(it.resources, it.settings) },
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    AppScreen(title = "Ресурси пристрою", onBack = onBack) {
        val memory = s.memory
        val battery = s.battery
        if (memory == null || battery == null) {
            LoadingBox()
            return@AppScreen
        }
        AdaptivePanels(
            main = {
                Row(Modifier.testTag("resources"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        "Процесор",
                        "${s.cpuPercent.fixed(1)} %",
                        Modifier.weight(1f),
                        ResourceMath.level(s.cpuPercent, s.settings.cpuWarnPercent).tone(),
                    )
                    MetricTile(
                        "Пам'ять",
                        "${memory.usedPercent.fixed(0)} %",
                        Modifier.weight(1f),
                        ResourceMath.level(memory.usedPercent, s.settings.memoryWarnPercent).tone(),
                    )
                    MetricTile(
                        "Батарея",
                        "${battery.levelPercent} %",
                        Modifier.weight(1f),
                        ResourceMath.batteryLevel(battery.levelPercent, battery.charging).tone(),
                    )
                }
                SectionCard(title = "Процесор застосунку") {
                    Sparkline(s.cpuHistory, threshold = s.settings.cpuWarnPercent.toDouble())
                    InfoRow("Ядра / потоки", "${s.cpu?.cores} / ${s.cpu?.threads}")
                }
                SectionCard(title = "Пам'ять") {
                    Sparkline(s.memoryHistory, threshold = s.settings.memoryWarnPercent.toDouble())
                    InfoRow("Вільно", "${formatBytes(memory.availableBytes)} з ${formatBytes(memory.totalBytes)}")
                    InfoRow("Купа застосунку", "${formatBytes(memory.heapUsedBytes)} (${memory.heapPercent.fixed(0)} %)")
                }
            },
            side = {
                SectionCard(title = "Батарея та мережа") {
                    InfoRow("Стан", if (battery.charging) "заряджається" else "розряджається")
                    InfoRow("Температура / напруга", "${battery.temperatureC.fixed(1)} °C / ${battery.voltageV.fixed(2)} В")
                    InfoRow("Мережа", s.network?.transport.orEmpty())
                    InfoRow("Отримання / надсилання", "${formatBytes(s.rxRate.toLong())}/с / ${formatBytes(s.txRate.toLong())}/с")
                }
                s.storage?.let { st ->
                    SectionCard(title = "Сховище") {
                        InfoRow("Вільно", "${formatBytes(st.freeBytes)} з ${formatBytes(st.totalBytes)}")
                        st.appBytes.forEach { (name, bytes) -> InfoRow(name, formatBytes(bytes)) }
                    }
                }
                SectionCard(title = "Налаштування опитування") {
                    ChipGroup(
                        listOf(500L, 1_000L, 2_000L),
                        { it == s.settings.periodMs },
                        { "${(it / 1000.0).fmt()} с" },
                        { viewModel.setSettings(s.settings.copy(periodMs = it)) },
                    )
                    SwitchRow(
                        "Економія заряду",
                        s.settings.saver,
                        { viewModel.setSettings(s.settings.copy(saver = it)) },
                        subtitle = "Нижче 20 % опитування рідшає втричі (зараз ${(s.periodMs / 1000.0).fmt()} с)",
                    )
                    SliderRow(
                        "Поріг процесора",
                        "${s.settings.cpuWarnPercent} %",
                        s.settings.cpuWarnPercent.toFloat(),
                        10f..95f,
                        { viewModel.setSettings(s.settings.copy(cpuWarnPercent = it.toInt())) },
                    )
                    SliderRow(
                        "Поріг пам'яті",
                        "${s.settings.memoryWarnPercent} %",
                        s.settings.memoryWarnPercent.toFloat(),
                        30f..95f,
                        { viewModel.setSettings(s.settings.copy(memoryWarnPercent = it.toInt())) },
                    )
                }
            },
        )
    }
}
