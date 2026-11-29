package com.example.myapplication.unit

import com.example.myapplication.pw21.domain.AtsStage
import com.example.myapplication.pw21.domain.BusSimulator
import com.example.myapplication.pw21.domain.Phase
import com.example.myapplication.pw21.domain.PhaseMath
import com.example.myapplication.pw21.domain.Phasor
import com.example.myapplication.pw21.domain.Quality
import com.example.myapplication.pw21.domain.SimState
import com.example.myapplication.pw21.domain.ThreePhase
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ПЗ 25 · модульні тести математики векторних діаграм і моделі АВР (ПЗ 21). */
class PhaseMathTest {

    @Test
    fun balancedSystemHasNoNegativeSequence() {
        val u = ThreePhase.balanced(230.0)
        val (zero, positive, negative) = PhaseMath.symmetrical(u)
        assertEquals(0.0, zero.abs, 1e-9)
        assertEquals(230.0, positive.abs, 1e-9)
        assertEquals(0.0, negative.abs, 1e-9)
        assertEquals(0.0, PhaseMath.unbalancePercent(u), 1e-9)
    }

    @Test
    fun lineVoltageIsSqrt3TimesPhaseVoltage() {
        val u = ThreePhase.balanced(230.0)
        assertEquals(230.0 * sqrt(3.0), PhaseMath.lineVoltage(u, Phase.A, Phase.B), 1e-9)
        assertEquals(398.37, PhaseMath.lineVoltage(u, Phase.C, Phase.A), 0.01)
    }

    @Test
    fun reversedPhaseOrderIsPureNegativeSequence() {
        val u = ThreePhase(Phasor(230.0, 0.0), Phasor(230.0, 120.0), Phasor(230.0, -120.0))
        val (_, positive, negative) = PhaseMath.symmetrical(u)
        assertEquals(0.0, positive.abs, 1e-9)
        assertEquals(230.0, negative.abs, 1e-9)
        // Ділення на нуль не допускається: функція повертає 0 замість нескінченності
        assertEquals(0.0, PhaseMath.unbalancePercent(u), 0.0)
    }

    @Test
    fun gensetUnbalanceMatchesManualCalculation() {
        // Ручний розрахунок у звіті: |U1| = 226,43 В, |U2| = 7,48 В, K2U = 3,30 %
        val m = PhaseMath.metrics(BusSimulator.GENSET_UNBALANCED, ThreePhase.balanced(0.0))
        assertEquals(226.43, m.positive, 0.01)
        assertEquals(7.48, m.negative, 0.01)
        assertEquals(3.30, m.unbalancePercent, 0.01)
        assertEquals(Quality.WARN, PhaseMath.unbalanceQuality(m.unbalancePercent))
        assertEquals(Quality.GOOD, PhaseMath.unbalanceQuality(PhaseMath.unbalancePercent(BusSimulator.GRID_UNBALANCED)))
    }

    @Test
    fun loadCurrentsGiveRequestedActivePowerAndPowerFactor() {
        val u = ThreePhase.balanced(230.0)
        val i = PhaseMath.loadCurrents(u, kw = 180.0, pf = 0.92)
        val (p, q) = PhaseMath.power(u, i)
        assertEquals(180.0, p, 1e-6)
        assertEquals(76.68, q, 0.01) // Q = P·tg(arccos 0,92)
        assertEquals(283.5, i.a.rms, 0.1) // I = 60 000 / (230 · 0,92)
        assertEquals(0.92, PhaseMath.metrics(u, i).powerFactor, 1e-9)
    }

    @Test
    fun unbalancedLoadSharesCurrentByPhase() {
        val i = PhaseMath.loadCurrents(ThreePhase.balanced(230.0), 180.0, 1.0, Triple(1.0, 1.4, 1.0))
        assertEquals(1.4, i.b.rms / i.a.rms, 1e-9)
        assertEquals(0.0, PhaseMath.loadCurrents(ThreePhase.balanced(0.0), 180.0, 0.9).a.rms, 0.0)
    }

    @Test
    fun instantaneousValueIsAmplitudeAtPeak() {
        assertEquals(230 * sqrt(2.0), PhaseMath.instantaneous(Phasor(230.0, 90.0), 50.0, 0.0), 1e-9)
        assertEquals(0.0, PhaseMath.instantaneous(Phasor(230.0, 0.0), 50.0, 0.01), 1e-9) // півперіоду
    }

    @Test
    fun qualityLimitsFollowStandard() {
        assertEquals(Quality.GOOD, PhaseMath.voltageQuality(240.0))
        assertEquals(Quality.WARN, PhaseMath.voltageQuality(212.0))
        assertEquals(Quality.BAD, PhaseMath.voltageQuality(200.0))
        assertEquals(Quality.GOOD, PhaseMath.frequencyQuality(50.1))
        assertEquals(Quality.WARN, PhaseMath.frequencyQuality(49.6))
        assertEquals(Quality.BAD, PhaseMath.frequencyQuality(48.6))
    }
}

class BusSimulatorTest {
    private val sim = BusSimulator()

    private fun run(start: SimState, seconds: Double, dt: Double = 0.05): SimState {
        var s = start
        repeat((seconds / dt).toInt()) { s = sim.step(s, dt) }
        return s
    }

    @Test
    fun outageGoesThroughUpsAndStartsGenset() {
        val s = run(SimState(gridAvailable = false), 20.0)
        assertEquals(listOf(AtsStage.GRID, AtsStage.OUTAGE, AtsStage.GENSET_START, AtsStage.GENSET), s.events.map { it.stage })
        val transfer = s.events.last().timeSec
        // 2 с затримки пуску + 5,75 с розгону до 49,5 Гц і 218,5 В
        assertEquals(7.8, transfer, 0.1)
        assertEquals(50.0, s.frequency, 0.05)
        assertEquals(BusSimulator.FULL_LOAD_KW, s.loadKw, 0.5)
    }

    @Test
    fun upsCarriesOnlyCriticalLoadDuringStart() {
        val s = run(SimState(gridAvailable = false), 3.0)
        assertEquals(AtsStage.GENSET_START, s.stage)
        assertEquals(BusSimulator.CRITICAL_LOAD_KW, s.loadKw, 1.0)
    }

    @Test
    fun loadStepCausesFrequencyDipThatRecovers() {
        var s = SimState(gridAvailable = false)
        var minFrequency = 50.0
        repeat(400) {
            s = sim.step(s, 0.05)
            if (s.stage == AtsStage.GENSET) minFrequency = minOf(minFrequency, s.frequency)
        }
        assertTrue("провал частоти $minFrequency", minFrequency < 49.0)
        assertEquals(50.0, s.frequency, 0.05)
    }

    @Test
    fun returnToGridAfterStableDelay() {
        val onGenset = run(SimState(gridAvailable = false), 15.0)
        val returning = run(onGenset.copy(gridAvailable = true), 3.0)
        assertEquals(AtsStage.RETURN_WAIT, returning.stage)
        val back = run(returning, 3.0)
        assertEquals(AtsStage.GRID, back.stage)
    }

    @Test
    fun gridReturnDuringStartCancelsTransfer() {
        val starting = run(SimState(gridAvailable = false), 4.0)
        assertEquals(AtsStage.GENSET_START, starting.stage)
        assertEquals(AtsStage.GRID, sim.step(starting.copy(gridAvailable = true), 0.05).stage)
    }

    @Test
    fun smoothStepAndLagAreBounded() {
        assertEquals(0.0, BusSimulator.smoothStep(-1.0), 0.0)
        assertEquals(0.5, BusSimulator.smoothStep(0.5), 1e-12)
        assertEquals(1.0, BusSimulator.smoothStep(3.0), 0.0)
        // За час τ інерційна ланка проходить 63,2 % шляху до цілі
        assertEquals(63.21, BusSimulator.lag(0.0, 100.0, 1.0, 1.0), 0.01)
    }
}
