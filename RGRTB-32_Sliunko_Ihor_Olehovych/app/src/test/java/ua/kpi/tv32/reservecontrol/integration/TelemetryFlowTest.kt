package ua.kpi.tv32.reservecontrol.integration

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.data.alert.AlertCenterImpl
import ua.kpi.tv32.reservecontrol.data.telemetry.AlertMonitor
import ua.kpi.tv32.reservecontrol.data.telemetry.OutageRecorder
import ua.kpi.tv32.reservecontrol.data.telemetry.TelemetryEngine
import ua.kpi.tv32.reservecontrol.domain.calc.AtsSimulator
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestRunner
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestState
import ua.kpi.tv32.reservecontrol.domain.usecase.TestStep
import ua.kpi.tv32.reservecontrol.testing.FakeAlertRepository
import ua.kpi.tv32.reservecontrol.testing.FakeAuth
import ua.kpi.tv32.reservecontrol.testing.FakeJournalRepository
import ua.kpi.tv32.reservecontrol.testing.FakeSettings
import ua.kpi.tv32.reservecontrol.testing.FakeSiteRepository
import ua.kpi.tv32.reservecontrol.testing.FakeTelemetryDao
import ua.kpi.tv32.reservecontrol.testing.Fixtures
import ua.kpi.tv32.reservecontrol.testing.RecordingPoster
import ua.kpi.tv32.reservecontrol.testing.RecordingScheduler

/** Ланцюжок «телеметрія → тривоги → журнал → реєстр» у віртуальному часі. */
@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryFlowTest {
    private val sites = FakeSiteRepository()
    private val journal = FakeJournalRepository()
    private val alerts = FakeAlertRepository()
    private val settings = FakeSettings()
    private val poster = RecordingPoster()
    private val scheduler = RecordingScheduler()
    private val dao = FakeTelemetryDao()

    private fun TestScope.engine(startOk: Boolean = true) = TelemetryEngine(
        backgroundScope, sites.sites, dao, AtsSimulator { _, _ -> startOk }, { Fixtures.NOW + currentTime },
    )

    private fun center() = AlertCenterImpl(alerts, settings, poster, scheduler) { Fixtures.NOW }

    @Test
    fun `outage is recorded to journal and registry`() = runTest {
        // Arrange
        val engine = engine()
        OutageRecorder(engine, sites, journal).start(backgroundScope)
        backgroundScope.launch { engine.live.collect {} }
        advanceTimeBy(1_000)
        // Act: 30 с без мережі
        engine.cutGrid("F-01")
        advanceTimeBy(30_000)
        assertEquals(AtsStage.GENSET, engine.live.value.getValue("F-01").stage)
        assertEquals(PowerStatus.RESERVE, sites.find("F-01")!!.facility.status)
        engine.restoreGrid("F-01")
        advanceTimeBy(8_000)
        // Assert
        val event = journal.data.value.single()
        assertEquals(OutageCause.GRID_FAILURE, event.cause)
        assertEquals(35, event.durationMin) // 35 с ≈ 35 хв модельного часу
        assertTrue(event.fuelL > 5)
        assertEquals(PowerStatus.GRID, sites.find("F-01")!!.facility.status)
        assertTrue(sites.levels.isNotEmpty())
    }

    @Test
    fun `engine stops without subscribers`() = runTest {
        val engine = engine()
        val job = launch { engine.live.collect {} }
        advanceTimeBy(1_000)
        job.cancel()
        advanceTimeBy(6_000)
        val frozen = engine.live.value["F-01"]?.timeMs
        advanceTimeBy(20_000)
        assertEquals(frozen, engine.live.value["F-01"]?.timeMs)
    }

    @Test
    fun `readings are sampled to database`() = runTest {
        val engine = engine()
        backgroundScope.launch { engine.live.collect {} }
        advanceTimeBy(61_000)
        assertEquals(3, dao.rows.size) // кожні 20 с
        assertTrue(dao.rows.all { it.power > 80 && it.voltage in 225.0..235.0 })
    }

    @Test
    fun `alert is raised once per violation and again after recovery`() = runTest {
        // Arrange
        val engine = engine()
        val monitor = AlertMonitor(engine, settings, center(), MutableStateFlow(true))
        monitor.start(backgroundScope)
        advanceTimeBy(2_000)
        // Act
        engine.cutGrid("F-01")
        advanceTimeBy(20_000)
        // Assert
        assertEquals(1, alerts.data.value.size)
        assertEquals("F-01:grid:CRITICAL", alerts.data.value.single().key)
        assertEquals(AlertCategory.ALARM, alerts.data.value.single().category)
        // Після підтвердження й відновлення нове відключення знову створює тривогу
        center().acknowledge(1, "Олена")
        engine.restoreGrid("F-01")
        advanceTimeBy(10_000)
        engine.cutGrid("F-01")
        advanceTimeBy(5_000)
        assertEquals(2, alerts.data.value.size)
    }

    @Test
    fun `monitor sleeps while app is in background`() = runTest {
        val active = MutableStateFlow(false)
        val engine = engine()
        AlertMonitor(engine, settings, center(), active).start(backgroundScope)
        advanceTimeBy(5_000)
        assertTrue(engine.live.value.isEmpty())
        active.value = true
        advanceTimeBy(2_000)
        assertFalse(engine.live.value.isEmpty())
    }

    @Test
    fun `alert center posts snoozes and reactivates`() = runTest {
        val center = center()
        val alert = center.raise("k", AlertCategory.WARNING, "t", "x", AlertOrigin.TELEMETRY, "F-01")!!
        assertEquals(listOf(alert.id), poster.posted)
        assertNull("дублікат не створюється", center.raise("k", AlertCategory.WARNING, "t", "x", AlertOrigin.TELEMETRY, "F-01"))
        center.snooze(alert.id, 60_000)
        assertEquals(listOf(alert.id to 60_000L), scheduler.scheduled)
        assertEquals(AlertStatus.SNOOZED, alerts.find(alert.id)!!.status)
        center.reactivate(alert.id)
        assertEquals(2, poster.posted.size)
        center.acknowledge(alert.id, "Олена")
        assertEquals("Олена", alerts.find(alert.id)!!.handledBy)
        center.reactivate(alert.id)
        assertEquals("підтверджена тривога не повертається", AlertStatus.ACKNOWLEDGED, alerts.find(alert.id)!!.status)
    }

    @Test
    fun `disabled category is stored but not posted`() = runTest {
        settings.setCategoryEnabled(AlertCategory.REMINDER, false)
        val alert = center().raise("k", AlertCategory.REMINDER, "t", "x", AlertOrigin.SCHEDULE, null)!!
        assertTrue(poster.posted.isEmpty())
        assertEquals(AlertStatus.ACTIVE, alerts.find(alert.id)!!.status)
    }

    @Test
    fun `ats test passes through all steps and reports result`() = runTest {
        // Arrange
        val engine = engine()
        val auth = FakeAuth()
        OutageRecorder(engine, sites, journal).start(backgroundScope)
        backgroundScope.launch { engine.live.collect {} }
        runCurrent()
        // Act
        val states = AtsTestRunner(engine, auth) { Fixtures.NOW + currentTime }.run("F-01").toList()
        advanceTimeBy(1_000)
        // Assert
        val steps = states.filterIsInstance<AtsTestState.Running>().map { it.step }.distinct()
        assertEquals(TestStep.entries, steps)
        val passed = states.last() as AtsTestState.Passed
        assertEquals(1, passed.attempts)
        assertTrue(passed.seconds in 15.0..20.0)
        assertEquals(listOf(true), auth.reports)
        assertEquals(OutageCause.TEST, journal.data.value.single().cause)
    }

    @Test
    fun `ats test fails when genset does not start and grid is restored`() = runTest {
        val engine = engine(startOk = false)
        val auth = FakeAuth()
        backgroundScope.launch { engine.live.collect {} }
        runCurrent()
        val result = AtsTestRunner(engine, auth) { Fixtures.NOW + currentTime }.run("F-01").toList().last()
        assertEquals(AtsTestState.Failed(TestStep.GENSET_START, "ДГУ не запустився за 3 спроби"), result)
        assertTrue(engine.live.value.getValue("F-01").gridAvailable)
        assertEquals(listOf(false), auth.reports)
    }

    @Test
    fun `cancelled test returns grid`() = runTest {
        val engine = engine()
        backgroundScope.launch { engine.live.collect {} }
        runCurrent()
        val job = launch { AtsTestRunner(engine, FakeAuth()) { Fixtures.NOW + currentTime }.run("F-01").collect {} }
        advanceTimeBy(5_000)
        assertFalse(engine.live.value.getValue("F-01").gridAvailable)
        job.cancel()
        advanceTimeBy(8_000)
        assertEquals(AtsStage.GRID, engine.live.value.getValue("F-01").stage)
    }

    @Test
    fun `test is blocked without fuel genset or grid`() = runTest {
        val runner = AtsTestRunner(engine(), FakeAuth())
        val config = AtsSimulator.configOf(Fixtures.site())
        val state = AtsSimulator().initial(config, 0)
        assertNull(runner.blockedReason(state, config))
        assertEquals("Палива менше 10 % бака", runner.blockedReason(state.copy(fuelL = 50.0), config))
        assertEquals("На об'єкті немає ДГУ", runner.blockedReason(state, config.copy(gensetKw = 0.0)))
        assertEquals("Об'єкт уже живиться від резерву", runner.blockedReason(state.copy(stage = AtsStage.GENSET), config))
        assertEquals("Немає телеметрії об'єкта", runner.blockedReason(null, config))
    }

    @Test
    fun `thresholds change is applied immediately`() = runTest {
        val engine = engine()
        val center = center()
        val monitor = AlertMonitor(engine, settings, center, MutableStateFlow(true))
        backgroundScope.launch { engine.live.collect {} }
        advanceTimeBy(1_000)
        monitor.check(engine.live.first(), Thresholds())
        assertTrue(alerts.data.value.isEmpty())
        monitor.check(engine.live.first(), Thresholds(fuelWarnHours = 24.0)) // запас 20 год
        assertEquals("F-01:fuel:WARNING", alerts.data.value.single().key)
    }
}
