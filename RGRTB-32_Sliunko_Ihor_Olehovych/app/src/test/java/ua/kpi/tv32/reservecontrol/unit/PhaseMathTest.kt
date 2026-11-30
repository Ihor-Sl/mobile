package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.domain.calc.Phase
import ua.kpi.tv32.reservecontrol.domain.calc.PhaseMath
import ua.kpi.tv32.reservecontrol.domain.calc.Phasor
import ua.kpi.tv32.reservecontrol.domain.calc.Quality
import ua.kpi.tv32.reservecontrol.domain.calc.ThreePhase
import kotlin.math.sqrt

class PhaseMathTest {
    private val balanced = ThreePhase.balanced(230.0)

    @Test
    fun `line voltage of balanced system is root three times phase voltage`() {
        assertEquals(230 * sqrt(3.0), PhaseMath.lineVoltage(balanced, Phase.A, Phase.B), 1e-6)
    }

    @Test
    fun `balanced system has no negative sequence`() {
        val (zero, positive, negative) = PhaseMath.symmetrical(balanced)
        assertEquals(0.0, zero.abs, 1e-9)
        assertEquals(230.0, positive.abs, 1e-9)
        assertEquals(0.0, negative.abs, 1e-9)
        assertEquals(0.0, PhaseMath.unbalancePercent(balanced), 1e-9)
    }

    @Test
    fun `single phase drop gives expected unbalance`() {
        // UB = 200 В: U1 = (230 + 200 + 230) / 3 = 220; |U2| = (230 − 200) / 3 = 10 → 4,55 %
        val u = ThreePhase(Phasor(230.0, 0.0), Phasor(200.0, -120.0), Phasor(230.0, 120.0))
        assertEquals(10.0 / 220.0 * 100, PhaseMath.unbalancePercent(u), 1e-6)
        assertEquals(Quality.BAD, PhaseMath.unbalanceQuality(PhaseMath.unbalancePercent(u)))
    }

    @Test
    fun `currents reproduce the requested power`() {
        val i = PhaseMath.loadCurrents(balanced, 100.0, 0.92)
        val m = PhaseMath.metrics(balanced, i)
        assertEquals(100.0, m.activeKw, 1e-6)
        assertEquals(0.92, m.powerFactor, 1e-6)
        assertTrue(m.reactiveKvar > 0)
    }

    @Test
    fun `quality limits follow EN 50160`() {
        assertEquals(Quality.GOOD, PhaseMath.voltageQuality(241.5))
        assertEquals(Quality.WARN, PhaseMath.voltageQuality(250.0))
        assertEquals(Quality.BAD, PhaseMath.voltageQuality(200.0))
        assertEquals(Quality.GOOD, PhaseMath.frequencyQuality(50.2))
        assertEquals(Quality.WARN, PhaseMath.frequencyQuality(49.6))
        assertEquals(Quality.BAD, PhaseMath.frequencyQuality(48.6))
    }
}
