package com.example.myapplication.integration

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.myapplication.journal.JournalFormat
import com.example.myapplication.journal.JournalRepository
import com.example.myapplication.journal.OutageGenerator
import com.example.myapplication.journal.io.CsvCodec
import com.example.myapplication.pw25.data.DemoForecastService
import com.example.myapplication.pw25.data.OutageForecastService
import com.example.myapplication.pw25.domain.AutonomyField
import com.example.myapplication.pw25.domain.AutonomyForm
import com.example.myapplication.pw25.domain.OutageSlot
import com.example.myapplication.pw25.viewmodel.AutonomyViewModel
import com.example.myapplication.pw25.viewmodel.ForecastState
import com.example.myapplication.pw26.data.MonitorSettings
import com.example.myapplication.pw26.data.ResourceSource
import com.example.myapplication.pw26.data.SettingsStore
import com.example.myapplication.pw26.domain.BatterySample
import com.example.myapplication.pw26.domain.CpuSample
import com.example.myapplication.pw26.domain.MemorySample
import com.example.myapplication.pw26.domain.NetworkSample
import com.example.myapplication.pw26.domain.StorageSample
import com.example.myapplication.pw26.viewmodel.ResourceMonitorViewModel
import com.example.myapplication.ui.theme.AppearanceSettings
import com.example.myapplication.ui.theme.ThemeMode
import com.example.myapplication.ui.theme.ThemePalette
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description

private val TODAY: LocalDate = LocalDate.of(2026, 11, 27)

/** Підміняє Dispatchers.Main (viewModelScope) тестовим диспетчером із віртуальним часом. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = StandardTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** ПЗ 25 · інтеграційний тест: репозиторій журналу + CSV/JSON + реальна файлова система (тимчасова тека). */
@OptIn(ExperimentalCoroutinesApi::class)
class JournalRepositoryIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun repository(dispatcher: TestDispatcher) =
        JournalRepository(File(tmp.root, "journal"), io = dispatcher, today = { TODAY }, now = { TODAY.atTime(12, 0) })

    @Test
    fun firstLaunchCreatesSampleInBothFormats() = runTest {
        val repo = repository(StandardTestDispatcher(testScheduler))
        repo.init()
        assertEquals(OutageGenerator().generate(TODAY), repo.records.value)
        val files = repo.files.value
        assertTrue(files.getValue(JournalFormat.CSV).exists && files.getValue(JournalFormat.JSON).exists)
        assertTrue(File(tmp.root, "journal/outages.csv").readText().startsWith("﻿id,date,start"))
    }

    @Test
    fun changesSurviveRestartAndAreReadFromFile() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = repository(dispatcher)
        repo.init()
        val added = repo.add(repo.records.value.first().copy(note = "Додано в тесті, з комою"))
        repo.delete(repo.records.value.first().id)
        val restarted = repository(dispatcher).apply { init() }
        assertEquals(repo.records.value, restarted.records.value)
        assertTrue(restarted.records.value.any { it.id == added.id && it.note == "Додано в тесті, з комою" })
    }

    @Test
    fun importSkipsDuplicatesAndReportsBadRows() = runTest {
        val repo = repository(StandardTestDispatcher(testScheduler))
        repo.init()
        val before = repo.records.value.size
        val existing = repo.records.value.take(3)
        val fresh = existing.first().copy(date = TODAY.minusYears(1))
        val csv = CsvCodec.encode(existing + fresh) + "999,bad-date,10:00,60,UPS,TEST,40,0,OK,\r\n"
        val result = repo.import(csv, JournalRepository.detectFormat("export.csv", csv))
        assertEquals(1, result.added)
        assertEquals(3, result.duplicates)
        assertEquals(1, result.parsed.issues.size)
        assertEquals(before + 1, repo.records.value.size)
    }

    @Test
    fun loadOfCorruptedFileKeepsDataAndReportsIssue() = runTest {
        val repo = repository(StandardTestDispatcher(testScheduler))
        repo.init()
        val before = repo.records.value
        File(tmp.root, "journal/outages.json").writeText("{ зіпсований")
        val result = repo.load(JournalFormat.JSON)
        assertTrue(result.issues.isNotEmpty())
        assertEquals(before, repo.records.value)
    }

    @Test
    fun formatDetectionByNameAndContent() {
        assertEquals(JournalFormat.JSON, JournalRepository.detectFormat(null, "﻿  [ {}"))
        assertEquals(JournalFormat.CSV, JournalRepository.detectFormat("x.CSV", "{"))
        assertEquals(JournalFormat.CSV, JournalRepository.detectFormat(null, "id,date"))
    }
}

/** ПЗ 25 · ViewModel калькулятора з підміненим (mock) сервісом прогнозу та віртуальним часом. */
@OptIn(ExperimentalCoroutinesApi::class)
class AutonomyViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeForecast(var latency: Long = 300, var error: Exception? = null) : OutageForecastService {
        val calls = mutableListOf<String>()
        override suspend fun forecast(date: LocalDate, queue: String): List<OutageSlot> {
            calls += queue
            delay(latency)
            error?.let { throw it }
            return listOf(OutageSlot(LocalTime.of(8, 0), 240), OutageSlot(LocalTime.of(18, 0), 180))
        }
    }

    @Test
    fun initialStateIsCalculated() {
        val vm = AutonomyViewModel(FakeForecast(), today = { TODAY })
        assertEquals(20.49, vm.state.value.result!!.totalHours, 0.01)
        assertTrue(vm.state.value.errors.isEmpty())
    }

    @Test
    fun invalidInputShowsErrorsAndBlocksForecast() = runTest(main.dispatcher) {
        val service = FakeForecast()
        val vm = AutonomyViewModel(service, today = { TODAY })
        vm.onFormChange(vm.state.value.form.copy(load = "-5"))
        vm.requestForecast()
        advanceUntilIdle()
        assertEquals(setOf(AutonomyField.LOAD), vm.state.value.errors.keys)
        assertEquals(null, vm.state.value.result)
        assertTrue(service.calls.isEmpty())
        // Редагування поля прибирає його помилку ще до повторного розрахунку
        vm.onFormChange(vm.state.value.form.copy(load = "150"))
        assertTrue(vm.state.value.errors.isEmpty())
    }

    @Test
    fun forecastGoesLoadingThenReady() = runTest(main.dispatcher) {
        val vm = AutonomyViewModel(FakeForecast(latency = 1_000), today = { TODAY })
        vm.requestForecast()
        runCurrent()
        assertEquals(ForecastState.Loading, vm.state.value.forecast)
        advanceTimeBy(1_001)
        val ready = vm.state.value.forecast as ForecastState.Ready
        assertEquals(TODAY.plusDays(1), ready.date)
        assertEquals(344.4, ready.report.fuelNeededL, 1e-9)
        assertTrue(ready.report.enoughFuel)
    }

    @Test
    fun serviceErrorAndTimeoutAreShown() = runTest(main.dispatcher) {
        val service = FakeForecast(error = IOException("немає мережі"))
        val vm = AutonomyViewModel(service, today = { TODAY }, timeoutMs = 2_000)
        vm.requestForecast()
        advanceUntilIdle()
        assertEquals("Не вдалося отримати прогноз: немає мережі", (vm.state.value.forecast as ForecastState.Failed).message)

        service.error = null
        service.latency = 10_000
        vm.requestForecast()
        advanceTimeBy(2_001)
        assertEquals("Сервер не відповів за 2 с", (vm.state.value.forecast as ForecastState.Failed).message)
    }

    @Test
    fun newRequestCancelsPreviousOne() = runTest(main.dispatcher) {
        val service = FakeForecast(latency = 1_000)
        val vm = AutonomyViewModel(service, today = { TODAY })
        vm.requestForecast()
        advanceTimeBy(500)
        vm.onQueueChange("5.2")
        vm.requestForecast()
        advanceUntilIdle()
        assertEquals(listOf("3.1", "5.2"), service.calls)
        assertTrue(vm.state.value.forecast is ForecastState.Ready)
    }

    @Test
    fun demoServiceSimulatesLatencyAndOffline() = runTest {
        val demo = DemoForecastService(latencyMs = 1_200)
        val slots = demo.forecast(TODAY, "3.1")
        assertTrue(slots.size in 2..3)
        assertEquals(1_200, testScheduler.currentTime)
        demo.offline = true
        val error = runCatching { demo.forecast(TODAY, "3.1") }.exceptionOrNull()
        assertTrue(error is IOException)
    }
}

/**
 * Підробка DataStore у пам'яті: на Windows JVM реальний DataStore не може перейменувати тимчасовий файл
 * поверх наявного, тому збереження у файл перевіряється інструментальним тестом на пристрої (androidTest).
 */
class InMemoryPreferences : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    var writes = 0
        private set
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { writes++; state.value = it }
}

/** ПЗ 25 · налаштування теми й моніторингу: значення за замовчуванням, обмеження, незалежні потоки. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsStoreTest {

    @Test
    fun defaultsAndClampedValues() = runTest {
        val prefs = InMemoryPreferences()
        val store = SettingsStore(prefs)
        assertEquals(AppearanceSettings(), store.appearance.first())
        assertEquals(MonitorSettings(), store.monitor.first())
        store.setAppearance(AppearanceSettings(ThemeMode.DARK, ThemePalette.CONTRAST, fontScale = 2f))
        store.setMonitor(MonitorSettings(periodMs = 500, adaptiveSaver = false, cpuWarnPercent = 150, memoryWarnPercent = 5))
        assertEquals(AppearanceSettings(ThemeMode.DARK, ThemePalette.CONTRAST, fontScale = 1.3f), store.appearance.first())
        assertEquals(MonitorSettings(500, false, 100, 10), store.monitor.first())
        assertEquals(2, prefs.writes)
    }

    @Test
    fun appearanceFlowIgnoresMonitorChanges() = runTest(UnconfinedTestDispatcher()) {
        val store = SettingsStore(InMemoryPreferences())
        val seen = mutableListOf<AppearanceSettings>()
        val job = backgroundScope.launch { store.appearance.collect { seen += it } }
        store.setMonitor(MonitorSettings(periodMs = 2_000))
        store.setAppearance(AppearanceSettings(mode = ThemeMode.LIGHT))
        assertEquals(listOf(AppearanceSettings(), AppearanceSettings(mode = ThemeMode.LIGHT)), seen)
        job.cancel()
    }
}

/** ПЗ 25 · ViewModel моніторингу з підробленим джерелом ресурсів: періоди, історія, енергозбереження. */
@OptIn(ExperimentalCoroutinesApi::class)
class ResourceMonitorViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeSource(var battery: Int = 80, var charging: Boolean = false) : ResourceSource {
        var cpuCalls = 0
        var clock = 0L
        override fun cpu(): CpuSample {
            cpuCalls++
            clock += 1_000
            return CpuSample(processCpuMs = cpuCalls * 400L, elapsedMs = clock, cores = 4, threads = 20)
        }
        override fun memory() = MemorySample(8_000, 2_000, 500, false, 100, 400)
        override fun battery() = BatterySample(battery, charging, "не підключено", 30.0, 3.8, null, "добрий")
        override fun network() = NetworkSample(clock, cpuCalls * 2048L, 0, cpuCalls * 1024L, 0, "Wi-Fi", false)
        override fun storage() = StorageSample(1_000, 400, mapOf("Журнал" to 10L))
    }

    private val settings = SettingsStore(InMemoryPreferences())

    @Test
    fun samplesAreCollectedWithHistory() = runTest(main.dispatcher) {
        val source = FakeSource()
        val vm = ResourceMonitorViewModel(source, settings, io = main.dispatcher, compute = main.dispatcher)
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceTimeBy(5_500)
        val s = vm.uiState.value
        assertEquals(10.0, s.cpu!!.value.percent, 1e-9) // 400 мс CPU / (1000 мс · 4 ядра)
        assertEquals(75.0, s.memory!!.value.usedPercent, 1e-9)
        assertEquals(80, s.battery!!.value.levelPercent)
        assertTrue(s.cpuHistory.size >= 4)
        assertEquals(60.0, s.storage!!.value.usedPercent, 1e-9)
        assertFalse(s.saver)
        assertEquals(1_000L, s.periodMs)
        collector.cancel()
    }

    @Test
    fun lowBatteryEnablesSaverAndSlowsPolling() = runTest(main.dispatcher) {
        val source = FakeSource(battery = 15)
        val vm = ResourceMonitorViewModel(source, settings, io = main.dispatcher, compute = main.dispatcher)
        backgroundScope.launch { vm.uiState.collect {} }
        advanceTimeBy(1_000)
        assertTrue(vm.uiState.value.saver)
        assertEquals(3_000L, vm.uiState.value.periodMs)
        val calls = source.cpuCalls
        advanceTimeBy(9_000)
        assertEquals(3, source.cpuCalls - calls) // раз на 3 с замість щосекунди
    }

    @Test
    fun networkTestReportsDownloadedBytes() = runTest(main.dispatcher) {
        val vm = ResourceMonitorViewModel(
            FakeSource(), settings, io = main.dispatcher, compute = main.dispatcher,
            downloader = { progress -> progress(65_536); delay(100); progress(131_072); 131_072 },
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        vm.runNetworkTest()
        advanceTimeBy(50)
        assertTrue(vm.uiState.value.tests.networkRunning)
        assertEquals(65_536L, vm.uiState.value.tests.networkBytes)
        advanceTimeBy(100)
        assertEquals(131_072L, vm.uiState.value.tests.networkBytes)
        assertFalse(vm.uiState.value.tests.networkRunning)
        job.cancel()
    }

    @Test
    fun networkTestErrorIsShown() = runTest(main.dispatcher) {
        val vm = ResourceMonitorViewModel(
            FakeSource(), settings, io = main.dispatcher, compute = main.dispatcher,
            downloader = { throw IOException("timeout") },
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        vm.runNetworkTest()
        advanceTimeBy(100)
        assertEquals("timeout", vm.uiState.value.tests.networkError)
        job.cancel()
    }
}
