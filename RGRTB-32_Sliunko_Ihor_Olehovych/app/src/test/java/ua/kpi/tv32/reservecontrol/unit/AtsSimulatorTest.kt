package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.data.telemetry.OutageRecorder
import ua.kpi.tv32.reservecontrol.domain.calc.AlarmEvaluator
import ua.kpi.tv32.reservecontrol.domain.calc.AtsSimulator
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageProgress
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class AtsSimulatorTest {
    private val dt = 0.2
    private val config = AtsSimulator.configOf(Fixtures.site())

    private class Run(val sim: AtsSimulator, var config: SiteConfig, var state: LiveState) {
        var finished: OutageProgress? = null
        val stages = mutableListOf<AtsStage>()

        fun go(seconds: Double, dt: Double = 0.2): Run {
            repeat((seconds / dt).toInt()) {
                val r = sim.step(state, config, dt, state.timeMs + (dt * 1000).toLong())
                state = r.state
                r.finished?.let { finished = it }
                if (stages.lastOrNull() != state.stage) stages += state.stage
            }
            return this
        }

        fun grid(on: Boolean): Run {
            state = state.copy(gridAvailable = on)
            return this
        }
    }

    private fun run(config: SiteConfig = this.config, sim: AtsSimulator = AtsSimulator()) = Run(sim, config, sim.initial(config, 0))

    @Test
    fun `full scenario goes through all stages and returns to grid`() {
        // Arrange
        val run = run()
        // Act
        run.grid(false).go(20.0).grid(true).go(8.0)
        // Assert
        assertEquals(
            listOf(AtsStage.OUTAGE, AtsStage.GENSET_START, AtsStage.GENSET, AtsStage.RETURN_WAIT, AtsStage.GRID),
            run.stages,
        )
        assertNotNull(run.finished)
        assertNull(run.state.outage)
    }

    @Test
    fun `ups carries only critical load until genset is ready`() {
        val run = run().grid(false).go(4.0)
        assertEquals(SupplySource.UPS, run.state.stage.source)
        // 50 кВт · 0,9 = 45 кВт (± 1,5 % коливання)
        assertEquals(45.0, run.state.loadKw, 1.0)
        assertTrue(run.state.gensetFreq in 1.0..49.0)
        run.go(12.0)
        assertEquals(AtsStage.GENSET, run.state.stage)
        assertEquals(90.0, run.state.loadKw, 2.0)
        assertEquals(50.0, run.state.frequency, 0.1)
    }

    @Test
    fun `short dip does not start genset`() {
        val run = run().grid(false).go(1.0).grid(true).go(1.0)
        assertEquals(listOf(AtsStage.OUTAGE, AtsStage.GRID), run.stages)
    }

    @Test
    fun `unstable grid keeps load on genset`() {
        val run = run().grid(false).go(12.0).grid(true).go(3.0)
        assertEquals(AtsStage.RETURN_WAIT, run.state.stage)
        run.grid(false).go(1.0)
        assertEquals(AtsStage.GENSET, run.state.stage)
    }

    @Test
    fun `genset start is retried up to three times`() {
        // Arrange: пуск успішний лише з третьої спроби
        val run = run(sim = AtsSimulator { _, attempt -> attempt == 3 })
        // Act
        run.grid(false).go(30.0)
        // Assert
        assertEquals(AtsStage.GENSET, run.state.stage)
        assertEquals(3, run.state.outage!!.maxStartAttempt)
        val event = OutageRecorder.toEvent("F-01", run.state.outage!!)
        assertEquals(OutageStatus.DELAYED, event.status)
        assertEquals("Пуск ДГУ з 3-ї спроби", event.note)
    }

    @Test
    fun `failed start ends with blackout after battery reserve`() {
        // Arrange: АКБ 100 кВт·год, 45 кВт → 80 кВт·год вистачить на ~1,8 год = ~107 с модельного часу
        val run = run(sim = AtsSimulator { _, _ -> false })
        // Act
        run.grid(false).go(60.0)
        assertEquals(AtsStage.START_FAILED, run.state.stage)
        run.go(90.0)
        // Assert
        assertEquals(AtsStage.BLACKOUT, run.state.stage)
        assertEquals(20.0, run.state.socPercent, 0.5)
        assertEquals(0.0, run.state.loadKw, 0.5)
        run.grid(true).go(1.0)
        assertEquals(OutageStatus.FAILED, OutageRecorder.toEvent("F-01", run.finished!!).status)
    }

    @Test
    fun `fuel consumption follows the model in accelerated time`() {
        // Arrange: 60 с реального часу = 1 год модельного; 90 кВт → 50·(0,3+0,7·0,45) = 30,75 л/год
        val run = run().grid(false).go(12.0)
        val before = run.state.fuelL
        // Act
        run.go(60.0)
        // Assert
        assertEquals(30.75, before - run.state.fuelL, 0.5)
    }

    @Test
    fun `genset without fuel stops and battery takes the load`() {
        val run = run(config.copy(fuelL = 5.0)).grid(false).go(30.0)
        assertEquals(AtsStage.START_FAILED, run.state.stage)
        assertEquals(0.0, run.state.fuelL, 1e-9)
    }

    @Test
    fun `battery charges from grid`() {
        val run = run(config.copy(socPercent = 50.0)).go(60.0) // 1 модельна година, 12 %/год
        assertEquals(62.0, run.state.socPercent, 0.2)
    }

    @Test
    fun `registry changes are adopted without restart`() {
        // Arrange
        val sim = AtsSimulator()
        val state = sim.initial(config, 0).copy(fuelL = 400.0)
        // Act
        val untouched = sim.adopt(state, config)
        val refueled = sim.adopt(state, config.copy(fuelL = 900.0))
        // Assert
        assertEquals(400.0, untouched.fuelL, 1e-9)
        assertEquals(900.0, refueled.fuelL, 1e-9)
    }

    @Test
    fun `config disables genset for service fault and weak units`() {
        assertTrue(config.gensetAvailable)
        assertFalse(AtsSimulator.configOf(Fixtures.site(Fixtures.facility(status = PowerStatus.SERVICE))).gensetAvailable)
        assertFalse(AtsSimulator.configOf(Fixtures.site(Fixtures.facility(status = PowerStatus.FAULT))).gensetAvailable)
        assertFalse(AtsSimulator.configOf(Fixtures.site(genset = Fixtures.genset(rated = 40.0))).gensetAvailable)
        assertFalse(AtsSimulator.configOf(Fixtures.site(genset = null)).gensetAvailable)
    }

    @Test
    fun `weak genset supplies only critical load`() {
        val weak = AtsSimulator.configOf(Fixtures.site(genset = Fixtures.genset(rated = 70.0)))
        val run = run(weak).grid(false).go(20.0)
        assertEquals(45.0, run.state.loadKw, 1.0)
    }

    @Test
    fun `recorder converts progress to journal event`() {
        val progress = OutageProgress(1000, test = true, modelMinutes = 30.4, energyKwh = 45.0, fuelL = 12.34, gensetMinutes = 25.0)
        val event = OutageRecorder.toEvent("F-01", progress)
        assertEquals(OutageCause.TEST, event.cause)
        assertEquals(30, event.durationMin)
        assertEquals(SupplySource.GENSET, event.source)
        assertEquals(88.8, event.loadKw, 0.05)
        assertEquals(12.3, event.fuelL, 1e-9)
        assertTrue(event.problems().isEmpty())
    }

    @Test
    fun `alarms appear for outage and disappear in normal mode`() {
        val run = run()
        assertTrue(AlarmEvaluator.evaluate(run.go(2.0).state, config, Thresholds()).isEmpty())
        run.grid(false).go(3.0)
        val alarms = AlarmEvaluator.evaluate(run.state, config, Thresholds())
        assertEquals(listOf("grid"), alarms.map { it.code })
        assertEquals(AlarmLevel.CRITICAL, AlarmEvaluator.overall(alarms))
    }

    @Test
    fun `planned test does not raise grid alarm`() {
        val run = run()
        run.state = run.state.copy(gridAvailable = false, outage = OutageProgress(0, test = true))
        run.go(3.0)
        assertTrue(AlarmEvaluator.evaluate(run.state, config, Thresholds()).isEmpty())
    }

    @Test
    fun `fuel and battery alarms depend on thresholds`() {
        val state = run().go(1.0).state
        fun codes(s: LiveState, t: Thresholds = Thresholds()) = AlarmEvaluator.evaluate(s, config, t).map { it.code to it.level }
        assertTrue("fuel" to AlarmLevel.WARNING in codes(state.copy(fuelL = 200.0)))     // 6,2 год < 8
        assertTrue("fuel" to AlarmLevel.CRITICAL in codes(state.copy(fuelL = 50.0)))     // 1,5 год < 2
        assertTrue("soc" to AlarmLevel.WARNING in codes(state.copy(socPercent = 35.0)))
        assertTrue("soc" to AlarmLevel.CRITICAL in codes(state.copy(socPercent = 20.0)))
        assertTrue("temp" to AlarmLevel.WARNING in codes(state.copy(batteryTempC = 45.0)))
        assertTrue(codes(state.copy(fuelL = 200.0), Thresholds(fuelWarnHours = 5.0)).isEmpty())
    }

    @Test
    fun `unbalanced load on genset raises unbalance alarm`() {
        val run = run()
        run.state = run.state.copy(unbalanced = true)
        run.grid(false).go(25.0)
        assertTrue(AlarmEvaluator.evaluate(run.state, config, Thresholds()).any { it.code == "unbalance" })
    }
}
