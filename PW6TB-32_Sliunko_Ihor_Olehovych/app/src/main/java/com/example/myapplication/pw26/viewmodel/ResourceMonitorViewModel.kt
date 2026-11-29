package com.example.myapplication.pw26.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.pw21.domain.PhaseMath
import com.example.myapplication.pw21.domain.Phasor
import com.example.myapplication.pw21.domain.ThreePhase
import com.example.myapplication.pw26.data.MonitorSettings
import com.example.myapplication.pw26.data.ResourceSource
import com.example.myapplication.pw26.data.SettingsStore
import com.example.myapplication.pw26.domain.BatterySample
import com.example.myapplication.pw26.domain.MemorySample
import com.example.myapplication.pw26.domain.ResourceMath
import com.example.myapplication.pw26.domain.StorageSample
import com.example.myapplication.ui.theme.AppearanceSettings
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Resource(val label: String) { CPU("CPU"), MEMORY("Пам'ять"), BATTERY("Батарея"), NETWORK("Мережа"), STORAGE("Сховище") }

/** Значення з назвою потоку, у якому його виміряно (доказ фонової обробки). */
data class Sampled<T>(val value: T, val thread: String)

data class CpuState(val percent: Double, val threads: Int, val cores: Int)

data class NetworkState(val rxRate: Double, val txRate: Double, val appRxRate: Double, val appRxTotal: Long, val transport: String, val metered: Boolean)

/** Стан ручних перевірок навантаження. */
data class LoadTests(
    val cpuRunning: Boolean = false,
    val memoryMb: Int = 0,
    val networkBytes: Long = -1,
    val networkRunning: Boolean = false,
    val networkError: String? = null,
)

data class ResourceUiState(
    val cpu: Sampled<CpuState>? = null,
    val memory: Sampled<MemorySample>? = null,
    val battery: Sampled<BatterySample>? = null,
    val network: Sampled<NetworkState>? = null,
    val storage: Sampled<StorageSample>? = null,
    val cpuHistory: List<Double> = emptyList(),
    val memoryHistory: List<Double> = emptyList(),
    val batteryHistory: List<Double> = emptyList(),
    val networkHistory: List<Double> = emptyList(),
    val settings: MonitorSettings = MonitorSettings(),
    val appearance: AppearanceSettings = AppearanceSettings(),
    val saver: Boolean = false,
    val periodMs: Long = 1_000,
    val selected: Resource? = null,
    val tests: LoadTests = LoadTests(),
)

/**
 * ViewModel ПЗ 26. Кожен ресурс опитується окремим потоком даних із власним періодом у фонових потоках IO,
 * а обчислювальні тести навантаження виконуються на Default — вимірювання не блокують UI і не залежать від навантаження.
 * Період залежить від налаштувань і заряду батареї: в режимі енергозбереження опитування рідшає втричі.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ResourceMonitorViewModel(
    private val source: ResourceSource,
    private val settingsStore: SettingsStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val downloader: suspend ((Long) -> Unit) -> Long = ::downloadTestFile,
) : ViewModel() {
    private val selected = MutableStateFlow<Resource?>(null)
    private val tests = MutableStateFlow(LoadTests())
    private var cpuJob: Job? = null
    private var memoryJob: Job? = null
    private var networkJob: Job? = null

    private val settings = settingsStore.monitor.shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private fun <T> ticker(periodMs: Long, read: () -> T): Flow<Sampled<T>> = flow {
        while (true) {
            emit(Sampled(read(), Thread.currentThread().name))
            delay(periodMs)
        }
    }

    private val battery = settings.flatMapLatest { s -> ticker(s.periodMs * 2) { source.battery() } }
        .flowOn(io)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val saver = combine(battery, settings) { b, s -> ResourceMath.saverActive(b.value, s.adaptiveSaver) }.distinctUntilChanged()

    private val period = combine(settings, saver) { s, sv -> ResourceMath.effectivePeriod(s.periodMs, sv) }.distinctUntilChanged()

    private val cpu = period.flatMapLatest { p ->
        flow {
            var prev = source.cpu()
            while (true) {
                delay(p)
                val cur = source.cpu()
                emit(Sampled(CpuState(ResourceMath.cpuPercent(prev, cur), cur.threads, cur.cores), Thread.currentThread().name))
                prev = cur
            }
        }
        // Вимірювання — на IO: навантаження CPU-тестом займає всі потоки Default, і монітор «завмирав» би саме тоді,
        // коли його показники найважливіші (виявлено під час перевірки на емуляторі)
    }.flowOn(io)

    private val memory = period.flatMapLatest { p -> ticker(p) { source.memory() } }.flowOn(io)

    private val network = period.flatMapLatest { p ->
        flow {
            var prev = source.network()
            while (true) {
                delay(p)
                val cur = source.network()
                val dt = cur.timeMs - prev.timeMs
                emit(
                    Sampled(
                        NetworkState(
                            rxRate = ResourceMath.rate(prev.totalRx, cur.totalRx, dt),
                            txRate = ResourceMath.rate(prev.totalTx, cur.totalTx, dt),
                            appRxRate = ResourceMath.rate(prev.appRx, cur.appRx, dt),
                            appRxTotal = cur.appRx,
                            transport = cur.transport,
                            metered = cur.metered,
                        ),
                        Thread.currentThread().name,
                    ),
                )
                prev = cur
            }
        }
    }.flowOn(io)

    private val storage = ticker(STORAGE_PERIOD_MS) { source.storage() }.flowOn(io)

    private data class Histories(val cpu: List<Double> = emptyList(), val memory: List<Double> = emptyList(), val battery: List<Double> = emptyList(), val network: List<Double> = emptyList())

    private val cpuWithHistory = cpu.scan(null as Sampled<CpuState>? to emptyList<Double>()) { (_, h), s -> s to ResourceMath.append(h, s.value.percent) }
    private val memoryWithHistory = memory.scan(null as Sampled<MemorySample>? to emptyList<Double>()) { (_, h), s -> s to ResourceMath.append(h, s.value.usedPercent) }
    private val batteryWithHistory = battery.scan(null as Sampled<BatterySample>? to emptyList<Double>()) { (_, h), s -> s to ResourceMath.append(h, s.value.levelPercent.toDouble()) }
    private val networkWithHistory = network.scan(null as Sampled<NetworkState>? to emptyList<Double>()) { (_, h), s -> s to ResourceMath.append(h, s.value.rxRate / 1024) }

    private data class Meta(val settings: MonitorSettings, val appearance: AppearanceSettings, val saver: Boolean, val period: Long, val selected: Resource?, val tests: LoadTests)

    private val meta = combine(
        combine(settings, settingsStore.appearance) { s, a -> s to a },
        saver.onStart { emit(false) },
        period.onStart { emit(MonitorSettings().periodMs) },
        selected,
        tests,
    ) { (s, a), sv, p, sel, t -> Meta(s, a, sv, p, sel, t) }

    private val samples = combine(cpuWithHistory, memoryWithHistory, batteryWithHistory, networkWithHistory, storage.map<Sampled<StorageSample>, Sampled<StorageSample>?> { it }.onStart { emit(null) }) { c, m, b, n, st ->
        ResourceUiState(
            cpu = c.first, memory = m.first, battery = b.first, network = n.first, storage = st,
            cpuHistory = c.second, memoryHistory = m.second, batteryHistory = b.second, networkHistory = n.second,
        )
    }

    val uiState: StateFlow<ResourceUiState> = combine(samples, meta) { s, m ->
        s.copy(settings = m.settings, appearance = m.appearance, saver = m.saver, periodMs = m.period, selected = m.selected, tests = m.tests)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ResourceUiState())

    fun select(resource: Resource?) = selected.update { if (it == resource) null else resource }

    fun setAppearance(value: AppearanceSettings) = viewModelScope.launch { settingsStore.setAppearance(value) }

    fun setMonitor(value: MonitorSettings) = viewModelScope.launch { settingsStore.setMonitor(value) }

    /** Навантаження CPU на 10 с: на кожному ядрі — розрахунок несиметрії напруг (як у ПЗ 21). */
    fun toggleCpuStress(seconds: Int = 10) {
        if (cpuJob?.isActive == true) {
            cpuJob?.cancel()
            tests.update { it.copy(cpuRunning = false) }
            return
        }
        cpuJob = viewModelScope.launch {
            tests.update { it.copy(cpuRunning = true) }
            val until = System.currentTimeMillis() + seconds * 1000L
            val workers = (1..Runtime.getRuntime().availableProcessors()).map { k ->
                launch(compute) {
                    var angle = k.toDouble()
                    while (isActive && System.currentTimeMillis() < until) {
                        repeat(2_000) {
                            angle += PhaseMath.unbalancePercent(ThreePhase(Phasor(230.0, 0.0), Phasor(220.0 + angle % 10, -120.0), Phasor(231.0, 120.0)))
                        }
                    }
                }
            }
            workers.joinAll()
            tests.update { it.copy(cpuRunning = false) }
        }
    }

    /** Тимчасове виділення 64 МБ у купі застосунку (8 блоків по 8 МБ), звільнення через 8 с. */
    fun runMemoryTest() {
        if (memoryJob?.isActive == true) return
        memoryJob = viewModelScope.launch(compute) {
            val blocks = mutableListOf<ByteArray>()
            repeat(8) { i ->
                blocks += ByteArray(8 * 1024 * 1024) { (it + i).toByte() }
                tests.update { t -> t.copy(memoryMb = (i + 1) * 8) }
                delay(300)
            }
            delay(8_000)
            blocks.clear()
            System.gc()
            tests.update { it.copy(memoryMb = 0) }
        }
    }

    /** Завантаження тестового файлу для перевірки мережевого трафіку (лічильник байтів у реальному часі). */
    fun runNetworkTest() {
        if (networkJob?.isActive == true) return
        networkJob = viewModelScope.launch {
            tests.update { it.copy(networkRunning = true, networkBytes = 0, networkError = null) }
            try {
                val total = withContext(io) { downloader { bytes -> tests.update { t -> t.copy(networkBytes = bytes) } } }
                tests.update { it.copy(networkBytes = total) }
            } catch (e: Exception) {
                tests.update { it.copy(networkError = e.message ?: e.javaClass.simpleName) }
            } finally {
                tests.update { it.copy(networkRunning = false) }
            }
        }
    }

    companion object {
        const val STORAGE_PERIOD_MS = 10_000L
        const val TEST_URL = "https://speed.cloudflare.com/__down?bytes=5000000"

        /** Завантаження ~5 МБ без збереження на диск; прогрес повідомляється кожні 64 КБ. */
        suspend fun downloadTestFile(onProgress: (Long) -> Unit): Long {
            val connection = URL(TEST_URL).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            try {
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        onProgress(total)
                    }
                    return total
                }
            } finally {
                connection.disconnect()
            }
        }
    }
}
