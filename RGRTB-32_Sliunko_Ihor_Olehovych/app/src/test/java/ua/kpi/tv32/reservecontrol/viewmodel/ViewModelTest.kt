package ua.kpi.tv32.reservecontrol.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.data.device.SensorSource
import ua.kpi.tv32.reservecontrol.data.files.AttachmentFiles
import ua.kpi.tv32.reservecontrol.data.files.ExportFormat
import ua.kpi.tv32.reservecontrol.data.files.ReportFile
import ua.kpi.tv32.reservecontrol.data.files.ReportGenerator
import ua.kpi.tv32.reservecontrol.domain.calc.Coverage
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyInterval
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.calc.SiteQuery
import ua.kpi.tv32.reservecontrol.domain.calc.SiteSort
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.Loaded
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.QueueSchedule
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.Session
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.domain.model.WeatherHour
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import ua.kpi.tv32.reservecontrol.domain.report.ReportSection
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorLevel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorSample
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestRunner
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestState
import ua.kpi.tv32.reservecontrol.domain.validation.AuthField
import ua.kpi.tv32.reservecontrol.domain.validation.AuthForm
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyField
import ua.kpi.tv32.reservecontrol.domain.validation.UnitField
import ua.kpi.tv32.reservecontrol.feature.alerts.AlertsViewModel
import ua.kpi.tv32.reservecontrol.feature.analytics.AnalyticsViewModel
import ua.kpi.tv32.reservecontrol.feature.auth.AuthViewModel
import ua.kpi.tv32.reservecontrol.feature.autonomy.AutonomyViewModel
import ua.kpi.tv32.reservecontrol.feature.home.HomeViewModel
import ua.kpi.tv32.reservecontrol.feature.journal.EventEditViewModel
import ua.kpi.tv32.reservecontrol.feature.journal.JournalViewModel
import ua.kpi.tv32.reservecontrol.feature.monitor.MonitorViewModel
import ua.kpi.tv32.reservecontrol.feature.planning.PlanDay
import ua.kpi.tv32.reservecontrol.feature.planning.PlanningViewModel
import ua.kpi.tv32.reservecontrol.feature.reports.ReportsViewModel
import ua.kpi.tv32.reservecontrol.feature.sensors.SensorsViewModel
import ua.kpi.tv32.reservecontrol.feature.settings.AdminViewModel
import ua.kpi.tv32.reservecontrol.feature.sites.SiteDetailsViewModel
import ua.kpi.tv32.reservecontrol.feature.sites.SiteEditViewModel
import ua.kpi.tv32.reservecontrol.feature.sites.SitesViewModel
import ua.kpi.tv32.reservecontrol.feature.sites.UnitEditViewModel
import ua.kpi.tv32.reservecontrol.testing.FakeAlertRepository
import ua.kpi.tv32.reservecontrol.testing.FakeAttachments
import ua.kpi.tv32.reservecontrol.testing.FakeAuth
import ua.kpi.tv32.reservecontrol.testing.FakeJournalRepository
import ua.kpi.tv32.reservecontrol.testing.FakePlanning
import ua.kpi.tv32.reservecontrol.testing.FakeSettings
import ua.kpi.tv32.reservecontrol.testing.FakeSiteRepository
import ua.kpi.tv32.reservecontrol.testing.FakeTelemetry
import ua.kpi.tv32.reservecontrol.testing.Fixtures
import ua.kpi.tv32.reservecontrol.testing.MainDispatcherRule
import ua.kpi.tv32.reservecontrol.testing.RecordingCenter
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val now = { Fixtures.NOW }
    private val sites = FakeSiteRepository(
        listOf(
            Fixtures.site(),
            Fixtures.site(Fixtures.facility("F-02", "Насосна", queue = "2.1"), genset = null, ups = Fixtures.ups("F-02").copy(id = 5, inventory = "UPS-0002")),
        )
    )
    private val telemetry = FakeTelemetry()
    private val settings = FakeSettings()
    private val alerts = FakeAlertRepository()
    private val auth = FakeAuth()
    private val planning = FakePlanning()
    private val journal = FakeJournalRepository(listOf(Fixtures.event(1, startedAt = Fixtures.NOW - DAY_MS), Fixtures.event(2, "F-02", Fixtures.NOW - 2 * DAY_MS, 20, SupplySource.UPS, status = OutageStatus.FAILED)))

    /** Підписується на стан, як це робить екран, і виконує всі заплановані корутини. */
    private fun <T> TestScope.observe(state: StateFlow<T>): () -> T {
        backgroundScope.launch(main.dispatcher) { state.collect {} }
        advanceUntilIdle()
        return { runCurrent(); state.value }
    }

    private fun TestScope.messages(vm: MessageViewModel): List<String> {
        val list = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.messages.collect { list += it.text } }
        return list
    }

    // ---------- Вхід ----------

    @Test
    fun `auth restores saved session`() = runTest(main.dispatcher) {
        auth.stored = Session("admin", "Адмін", Role.ADMIN, "t", Long.MAX_VALUE)
        val vm = AuthViewModel(auth)
        assertTrue(vm.state.value.restoring)
        advanceUntilIdle()
        assertFalse(vm.state.value.restoring)
        assertEquals("admin", vm.session.value!!.username)
    }

    @Test
    fun `auth shows field errors only after submit`() = runTest(main.dispatcher) {
        val vm = AuthViewModel(auth)
        vm.setRegisterMode(true)
        vm.onForm(AuthForm(username = "x"))
        assertTrue(vm.state.value.errors.isEmpty())
        vm.submit()
        assertTrue(AuthField.USERNAME in vm.state.value.errors)
        vm.onForm(vm.state.value.form.copy(username = "valid_name"))
        assertFalse(AuthField.USERNAME in vm.state.value.errors)
    }

    @Test
    fun `auth shows server error and clears it on edit`() = runTest(main.dispatcher) {
        val vm = AuthViewModel(auth)
        auth.failure = AppException(AppError.Http(401, "invalid_credentials", "Невірний логін або пароль", null))
        vm.onForm(AuthForm(username = "admin", password = "x"))
        vm.submit()
        assertTrue(vm.state.value.busy)
        advanceUntilIdle()
        assertEquals("Невірний логін або пароль", vm.state.value.serverError)
        assertFalse(vm.state.value.busy)
        vm.onForm(vm.state.value.form.copy(password = "y"))
        assertNull(vm.state.value.serverError)
    }

    @Test
    fun `taken username is shown at the field`() = runTest(main.dispatcher) {
        val vm = AuthViewModel(auth)
        auth.failure = AppException(AppError.Http(409, "username_taken", "Логін зайнято", null))
        vm.setRegisterMode(true)
        vm.onForm(AuthForm("user_1", "Ім'я Прізвище", "a@b.ua", "Passw0rd", "Passw0rd"))
        vm.submit()
        advanceUntilIdle()
        assertEquals("Логін зайнято", vm.state.value.errors[AuthField.USERNAME])
    }

    // ---------- Огляд і реєстр ----------

    @Test
    fun `home collects readiness sources and outages`() = runTest(main.dispatcher) {
        // Arrange: о 12:00 відключення черги 2.1 триває, вікно черги 1.1 ще попереду, ранкове минуло
        planning.schedule = {
            Loaded(DaySchedule("2026-11-30", listOf(QueueSchedule("1.1", listOf(OutageWindow(4, 8), OutageWindow(16, 20))), QueueSchedule("2.1", listOf(OutageWindow(11, 14))), QueueSchedule("6.2", listOf(OutageWindow(20, 22)))), 0), false)
        }
        planning.forecast = { Loaded(WeatherForecast(listOf(WeatherHour(Fixtures.NOW, -3.0, 5.0), WeatherHour(Fixtures.NOW + 6 * HOUR_MS, -10.0, 16.0)), 0), false) }
        val vm = HomeViewModel(sites, telemetry, alerts, planning, now)
        // Act
        val state = observe(vm.state)
        telemetry.stage(AtsStage.GENSET)
        // Assert
        val s = state()
        assertEquals(2, s.readiness.total)
        assertEquals(listOf("F-01"), s.onReserve.map { it.site.id })
        assertEquals(listOf("F-02"), s.problems.map { it.site.id })
        assertEquals(listOf("2.1" to true, "1.1" to false), s.outages.map { it.queue to it.activeNow })
        assertEquals(-10.0, s.weather!!.min24h, 1e-9)
        assertEquals(0.72, s.weather!!.batteryFactor, 1e-9)
    }

    @Test
    fun `home keeps working without network`() = runTest(main.dispatcher) {
        planning.schedule = { throw java.net.UnknownHostException() }
        val state = observe(HomeViewModel(sites, telemetry, alerts, planning, now).state)
        assertEquals("Перевірте Wi-Fi або мобільні дані", state().planningError)
        assertEquals(2, state().readiness.total)
        assertNull(state().weather)
    }

    @Test
    fun `sites are filtered sorted and selected`() = runTest(main.dispatcher) {
        val vm = SitesViewModel(sites) { flowOf(GeoPoint(50.45, 30.52)) }
        val state = observe(vm.state)
        assertEquals(2, state().items.size)
        vm.select("F-02")
        assertEquals("F-02", state().selectedId)
        vm.onText("лікар")
        assertEquals(listOf("F-01"), state().items.map { it.site.id })
        assertNull("вибраний об'єкт прихований фільтром", state().selectedId)
        assertNull(state().location)
        vm.onPermission(true)
        advanceUntilIdle()
        assertEquals("F-01", state().nearest!!.site.id)
        vm.onQuery(SiteQuery(sort = SiteSort.DISTANCE))
        assertEquals(0.0, state().items.first().distanceKm!!, 1e-9)
    }

    @Test
    fun `gps failure does not break the list`() = runTest(main.dispatcher) {
        val vm = SitesViewModel(sites) { flow { throw IllegalStateException("gps off") } }
        val state = observe(vm.state)
        vm.onPermission(true)
        advanceUntilIdle()
        assertTrue(state().locationError)
        assertEquals(2, state().items.size)
    }

    @Test
    fun `sync reports result and errors`() = runTest(main.dispatcher) {
        val vm = SitesViewModel(sites) { flowOf() }
        val texts = messages(vm)
        vm.synchronize()
        assertTrue(vm.sync.value.running)
        advanceUntilIdle()
        assertFalse(vm.sync.value.running)
        sites.syncResult = Result.failure(AppException(AppError.NoInternet))
        vm.synchronize()
        advanceUntilIdle()
        assertEquals(listOf("Синхронізовано: надіслано 0, додано 1, оновлено 2", "Немає з'єднання: Перевірте Wi-Fi або мобільні дані"), texts)
    }

    @Test
    fun `details recalculate autonomy for critical load`() = runTest(main.dispatcher) {
        val vm = SiteDetailsViewModel("F-01", sites, telemetry, journal, FakeAttachments())
        val state = observe(vm.state)
        assertEquals(20.8, state().assessment!!.totalHours, 1e-6)
        vm.setCriticalOnly(true)
        // 50 кВт: 50·(0,3 + 0,7·0,25) = 23,75 л/год → 27,37 год + 1,6 год
        assertEquals(650 / 23.75 + 1.6, state().assessment!!.totalHours, 1e-6)
        assertEquals(listOf(1L), state().events.map { it.id })
    }

    @Test
    fun `refuel is limited by tank`() = runTest(main.dispatcher) {
        val vm = SiteDetailsViewModel("F-01", sites, telemetry, journal, FakeAttachments())
        vm.refuel(sites.find("F-01")!!.genset!!, 10_000.0)
        advanceUntilIdle()
        assertEquals(1000.0, sites.find("F-01")!!.genset!!.fuelL, 1e-9)
    }

    @Test
    fun `access error is shown as message`() = runTest(main.dispatcher) {
        val vm = SiteDetailsViewModel("F-01", sites, telemetry, journal, FakeAttachments())
        val texts = messages(vm)
        sites.failure = AppException(AppError.Http(403, "forbidden", null, null))
        vm.delete()
        advanceUntilIdle()
        assertEquals("Помилка 403: Недостатньо прав для цієї операції", texts.single())
        assertFalse(vm.state.value.deleted)
    }

    @Test
    fun `site form loads validates and saves`() = runTest(main.dispatcher) {
        val vm = SiteEditViewModel("F-01", sites, now)
        advanceUntilIdle()
        assertEquals("Лікарня", vm.state.value.form.name)
        vm.onForm(vm.state.value.form.copy(critical = "500"))
        vm.save()
        assertEquals(1, vm.state.value.errors.size)
        vm.onForm(vm.state.value.form.copy(critical = "70", name = "Лікарня № 5"))
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        assertEquals(70.0, sites.find("F-01")!!.facility.criticalLoadKw, 1e-9)
    }

    @Test
    fun `site form does not freeze automatic reserve status`() = runTest(main.dispatcher) {
        sites.updateStatus("F-01", PowerStatus.RESERVE)
        val vm = SiteEditViewModel("F-01", sites, now)
        advanceUntilIdle()
        sites.updateStatus("F-01", PowerStatus.GRID) // мережа повернулась, поки форму відкрито
        vm.save()
        advanceUntilIdle()
        assertEquals(PowerStatus.GRID, sites.find("F-01")!!.facility.status)
    }

    @Test
    fun `unit form rejects duplicate inventory`() = runTest(main.dispatcher) {
        val vm = UnitEditViewModel("F-02", 0, sites, now)
        vm.onForm(vm.state.value.form.copy(inventory = "DGU-0001", rated = "50", tank = "100", fuel = "50", rate = "12"))
        vm.save()
        advanceUntilIdle()
        assertEquals("Номер уже використовується", vm.state.value.errors[UnitField.INVENTORY])
        vm.onForm(vm.state.value.form.copy(inventory = "DGU-0077"))
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        assertEquals("DGU-0077", sites.find("F-02")!!.genset!!.inventory)
    }

    // ---------- Моніторинг ----------

    @Test
    fun `monitor shows alarms and fuel hours`() = runTest(main.dispatcher) {
        val vm = MonitorViewModel("F-01", telemetry, settings, AtsTestRunner(telemetry, auth))
        val state = observe(vm.state)
        assertEquals(20.0, state().fuelHours, 1e-6)
        assertTrue(state().alarms.isEmpty())
        vm.cutGrid()
        assertEquals(listOf("grid"), state().alarms.map { it.code })
        telemetry.set { it.copy(socPercent = 30.0) }
        assertEquals(listOf("grid", "soc"), state().alarms.map { it.code })
        vm.restoreGrid()
        assertEquals(listOf("cut", "restore"), telemetry.commands)
    }

    @Test
    fun `monitor drives ats test and reports result`() = runTest(main.dispatcher) {
        // Arrange
        val vm = MonitorViewModel("F-01", telemetry, settings, AtsTestRunner(telemetry, auth, now))
        val state = observe(vm.state)
        val texts = messages(vm)
        assertNull(state().testBlocked)
        // Act: тест сам проводить модель через етапи
        vm.startTest()
        advanceUntilIdle()
        listOf(AtsStage.OUTAGE to 0.0, AtsStage.GENSET_START to 0.0, AtsStage.GENSET to 3.0, AtsStage.RETURN_WAIT to 0.0, AtsStage.GRID to 0.0).forEach { (stage, time) ->
            telemetry.stage(stage, 1, time)
            advanceUntilIdle()
        }
        // Assert
        assertTrue(state().test is AtsTestState.Passed)
        assertEquals("test", telemetry.commands.first())
        assertTrue("restore" in telemetry.commands)
        assertEquals("Випробування пройдено, запис додано до журналу", texts.single())
    }

    @Test
    fun `sensors raise one alert per crossing during inspection`() = runTest(main.dispatcher) {
        val samples = MutableStateFlow(SensorSample(SensorChannel.ROOM_TEMP, 20.0))
        val source = object : SensorSource {
            override fun isAvailable(channel: SensorChannel) = channel == SensorChannel.ROOM_TEMP
            override fun samples(channel: SensorChannel): Flow<SensorSample> = samples
        }
        val center = RecordingCenter()
        val vm = SensorsViewModel(source, settings, sites, center)
        val state = observe(vm.state)
        samples.value = SensorSample(SensorChannel.ROOM_TEMP, 50.0, 1)
        advanceUntilIdle()
        assertTrue("поза обходом тривоги не створюються", center.raised.isEmpty())
        vm.setInspecting(true)
        advanceUntilIdle()
        samples.value = SensorSample(SensorChannel.ROOM_TEMP, 51.0, 2)
        advanceUntilIdle()
        assertEquals(listOf("F-01:sensor:ROOM_TEMP"), center.raised)
        samples.value = SensorSample(SensorChannel.ROOM_TEMP, 20.0, 3)
        advanceUntilIdle()
        samples.value = SensorSample(SensorChannel.ROOM_TEMP, 52.0, 4)
        advanceUntilIdle()
        assertEquals(2, center.raised.size)
        assertEquals(SensorLevel.ALARM, state().cards.first { it.channel == SensorChannel.ROOM_TEMP }.level)
        assertFalse(state().cards.first { it.channel == SensorChannel.LIGHT }.available)
    }

    // ---------- Планування та автономність ----------

    @Test
    fun `planning combines schedule and weather`() = runTest(main.dispatcher) {
        planning.schedule = { Loaded(DaySchedule("d", listOf(QueueSchedule("2.1", listOf(OutageWindow(0, 4)))), 0), false) }
        planning.forecast = { Loaded(WeatherForecast(listOf(WeatherHour(Fixtures.NOW, 0.0, 2.0)), 0), true) }
        val vm = PlanningViewModel(sites, planning, now)
        val state = observe(vm.state)
        assertEquals(0.0, state().temperatureC, 1e-9)
        assertEquals("Збережений прогноз погоди", state().weatherNote)
        assertEquals(Coverage.SHORTAGE, state().plan.first { it.site.id == "F-02" }.coverage)
        assertEquals(0.64, state().plan.first { it.site.id == "F-02" }.autonomyH, 1e-9)
        vm.setUseWeather(false)
        assertEquals(0.8, state().plan.first { it.site.id == "F-02" }.autonomyH, 1e-9)
        vm.setFilter(Coverage.SECURED)
        assertEquals(listOf("F-01"), state().plan.map { it.site.id })
        assertEquals("підсумок не залежить від фільтра", 1, state().summary.shortage)
    }

    @Test
    fun `planning switches day and shows cache warning`() = runTest(main.dispatcher) {
        val vm = PlanningViewModel(sites, planning, now)
        val state = observe(vm.state)
        planning.schedule = { Loaded(DaySchedule("d", emptyList(), 5), true, "офлайн") }
        vm.setDay(PlanDay.TOMORROW)
        advanceUntilIdle()
        assertEquals(listOf("2026-11-30", "2026-12-01"), planning.dates)
        assertEquals(5L, state().cachedAt)
        assertNull(state().currentHour)
    }

    @Test
    fun `planning shows error without cache`() = runTest(main.dispatcher) {
        planning.schedule = { throw AppException(AppError.Http(500, null, null, null)) }
        val state = observe(PlanningViewModel(sites, planning, now).state)
        assertEquals("Помилка 500", state().error!!.title)
        assertFalse(state().loading)
    }

    @Test
    fun `calculator is filled from registry and reacts to input`() = runTest(main.dispatcher) {
        val vm = AutonomyViewModel("F-01", sites, planning, now)
        advanceUntilIdle()
        assertEquals(20.8, vm.state.value.result!!.totalHours, 1e-6)
        vm.onField(AutonomyField.FUEL, "1300")
        assertEquals(40.8, vm.state.value.result!!.totalHours, 1e-6)
        vm.onField(AutonomyField.LOAD, "abc")
        assertNull(vm.state.value.result)
        assertEquals("Некоректне число", vm.state.value.errors[AutonomyField.LOAD])
        vm.criticalOnly()
        assertEquals("50", vm.state.value.fields[AutonomyField.LOAD])
        assertNotNull(vm.state.value.result)
        assertEquals(4, vm.state.value.modes.size)
    }

    @Test
    fun `calculator saves levels and uses forecast`() = runTest(main.dispatcher) {
        planning.forecast = { Loaded(WeatherForecast(listOf(WeatherHour(Fixtures.NOW + HOUR_MS, -7.5, 2.0)), 0), false) }
        val vm = AutonomyViewModel("F-01", sites, planning, now)
        advanceUntilIdle()
        vm.useForecastTemperature()
        advanceUntilIdle()
        assertEquals("-7,5", vm.state.value.fields[AutonomyField.TEMPERATURE])
        vm.onField(AutonomyField.FUEL, "800")
        vm.saveToRegistry()
        advanceUntilIdle()
        assertEquals(800.0, sites.find("F-01")!!.genset!!.fuelL, 1e-9)
    }

    // ---------- Журнал, аналітика, звіти, тривоги ----------

    @Test
    fun `journal deletes with undo`() = runTest(main.dispatcher) {
        val vm = JournalViewModel(journal, sites, now)
        val state = observe(vm.state)
        val actions = mutableListOf<() -> Unit>()
        backgroundScope.launch(main.dispatcher) { vm.messages.collect { actions += it.onAction } }
        vm.delete(state().events.first())
        advanceUntilIdle()
        assertEquals(1, state().events.size)
        actions.single()()
        advanceUntilIdle()
        assertEquals(2, state().events.size)
    }

    @Test
    fun `journal export and import round trip`() = runTest(main.dispatcher) {
        val vm = JournalViewModel(journal, sites, now)
        val state = observe(vm.state)
        val csv = vm.export(ExportFormat.CSV)
        vm.importText(csv)
        advanceUntilIdle()
        assertEquals(0, vm.report.value!!.added)
        assertEquals(2, vm.report.value!!.duplicates)
        journal.data.value = emptyList()
        vm.importText(csv.replace("F-02", "F-99"))
        advanceUntilIdle()
        assertEquals(1, vm.report.value!!.added)
        assertTrue(vm.report.value!!.issues.single().message.contains("F-99"))
        assertEquals(1, state().events.size)
        vm.closeReport()
        assertNull(vm.report.value)
    }

    @Test
    fun `journal query changes statistics`() = runTest(main.dispatcher) {
        val vm = JournalViewModel(journal, sites, now)
        val state = observe(vm.state)
        assertEquals(2, state().stats!!.count)
        vm.onQuery(state().query.copy(problemsOnly = true))
        assertEquals(1, state().stats!!.problems)
        assertEquals("Насосна", state().siteName(state().events.single().facilityId))
        vm.onText("немає")
        assertTrue(state().events.isEmpty())
    }

    @Test
    fun `scada import shows message`() = runTest(main.dispatcher) {
        val vm = JournalViewModel(journal, sites, now)
        val texts = messages(vm)
        vm.importScada()
        assertTrue(vm.importing.value)
        advanceUntilIdle()
        assertFalse(vm.importing.value)
        journal.scada = Result.failure(AppException(AppError.Timeout))
        vm.importScada()
        advanceUntilIdle()
        assertEquals(listOf("Імпортовано подій SCADA: 3", "Час очікування вичерпано: Сервер не відповів вчасно"), texts)
    }

    @Test
    fun `event form estimates fuel and saves`() = runTest(main.dispatcher) {
        val vm = EventEditViewModel(0, "F-01", journal, sites, now)
        advanceUntilIdle()
        val form = vm.state.value.form.copy(load = "100", duration = "120")
        assertEquals(65.0, vm.estimateFuel(form)!!, 1e-9)
        assertNull(vm.estimateFuel(form.copy(source = SupplySource.UPS)))
        vm.onForm(form.copy(fuel = "65"))
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        assertEquals(3, journal.data.value.size)
    }

    @Test
    fun `event form edits existing record`() = runTest(main.dispatcher) {
        val vm = EventEditViewModel(2, null, journal, sites, now)
        advanceUntilIdle()
        assertEquals("F-02", vm.state.value.form.facilityId)
        vm.onForm(vm.state.value.form.copy(note = "уточнено"))
        vm.save()
        advanceUntilIdle()
        assertEquals("уточнено", journal.data.value.first { it.id == 2L }.note)
        assertEquals(2, journal.data.value.size)
    }

    @Test
    fun `analytics reacts to site period and interval`() = runTest(main.dispatcher) {
        telemetry.energyData = (0 until 24).map { EnergyHour(Fixtures.NOW - it * HOUR_MS, 10.0, 0.0, 0.0) }
        val vm = AnalyticsViewModel(sites, journal, telemetry, now)
        val state = observe(vm.state)
        assertEquals(2, state().stats!!.count)
        vm.setSite("F-02")
        advanceUntilIdle()
        assertEquals(1, state().stats!!.count)
        vm.setPreset(PeriodPreset.WEEK)
        vm.setInterval(EnergyInterval.DAY)
        advanceUntilIdle()
        assertEquals(7, state().buckets.size)
        assertEquals(240.0, state().energyStats!!.total, 1e-9)
        assertEquals(24, state().trend.size)
    }

    private class FakeGenerator : ReportGenerator {
        override val reports = MutableStateFlow<List<ReportFile>>(emptyList())
        var data: ReportData? = null
        override suspend fun refresh() = Unit
        override suspend fun generate(data: ReportData, onProgress: (Float) -> Unit): ReportFile {
            this.data = data
            onProgress(1f)
            return ReportFile(File("r.pdf"), 2048, 0, 3).also { reports.value = listOf(it) }
        }
        override suspend fun delete(report: ReportFile) { reports.value = emptyList() }
        override suspend fun page(report: ReportFile, index: Int, width: Int) = throw UnsupportedOperationException()
    }

    @Test
    fun `report contains selected site and sections`() = runTest(main.dispatcher) {
        val generator = FakeGenerator()
        val vm = ReportsViewModel(sites, journal, FakeAttachments(), AttachmentFiles(File("x")), generator, { "Олена Коваль" }, now)
        val state = observe(vm.state)
        val texts = messages(vm)
        vm.setSite("F-02")
        vm.toggle(ReportSection.PHOTOS)
        vm.generate()
        advanceUntilIdle()
        assertEquals("Насосна", generator.data!!.request.title)
        assertEquals("Олена Коваль", generator.data!!.request.responsible)
        assertEquals(1, generator.data!!.events.size)
        assertFalse(ReportSection.PHOTOS in generator.data!!.request.sections)
        assertNull(state().progress)
        assertEquals("Звіт сформовано: 3 стор., 2,0 КБ", texts.single())
    }

    @Test
    fun `report without sections is not generated`() = runTest(main.dispatcher) {
        val generator = FakeGenerator()
        val vm = ReportsViewModel(sites, journal, FakeAttachments(), AttachmentFiles(File("x")), generator, { "" }, now)
        ReportSection.entries.forEach(vm::toggle)
        vm.generate()
        advanceUntilIdle()
        assertNull(generator.data)
    }

    @Test
    fun `alerts are filtered and acknowledged`() = runTest(main.dispatcher) {
        fun alert(id: Long, status: AlertStatus) = Alert(id, "k$id", AlertCategory.ALARM, "t", "x", AlertOrigin.TELEMETRY, "F-01", id, status = status)
        alerts.data.value = listOf(alert(1, AlertStatus.ACTIVE), alert(2, AlertStatus.ACTIVE), alert(3, AlertStatus.ACKNOWLEDGED))
        val center = RecordingCenter()
        val vm = AlertsViewModel(alerts, center, settings) { "Олена" }
        val state = observe(vm.state)
        assertEquals(listOf(1L, 2L), state().alerts.map { it.id })
        vm.acknowledgeAll()
        vm.snooze(2)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), center.acknowledged)
        assertEquals(listOf(2L), center.snoozed)
        vm.toggle(AlertStatus.ACKNOWLEDGED)
        assertEquals(3, state().alerts.size)
        vm.toggle(AlertCategory.REMINDER)
        assertTrue(state().alerts.isEmpty())
        vm.setEnabled(AlertCategory.WARNING, false)
        advanceUntilIdle()
        assertFalse(AlertCategory.WARNING in state().enabled)
    }

    @Test
    fun `admin changes role and shows access error`() = runTest(main.dispatcher) {
        val vm = AdminViewModel(auth)
        advanceUntilIdle()
        vm.setRole(vm.state.value.users.single(), Role.OPERATOR)
        advanceUntilIdle()
        assertEquals(Role.OPERATOR, vm.state.value.users.single().role)
        auth.failure = AppException(AppError.Http(403, "forbidden", null, null))
        vm.refresh()
        advanceUntilIdle()
        assertEquals("Помилка 403", vm.state.value.error!!.title)
    }
}
