package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.data.alert.MaintenanceRules
import ua.kpi.tv32.reservecontrol.domain.calc.BatterySample
import ua.kpi.tv32.reservecontrol.domain.calc.CpuSample
import ua.kpi.tv32.reservecontrol.domain.calc.ResourceLevel
import ua.kpi.tv32.reservecontrol.domain.calc.ResourceMath
import ua.kpi.tv32.reservecontrol.domain.sensor.ChannelStats
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorLevel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorRules
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorSample
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class SensorsAndResourcesTest {

    @Test
    fun `vibration is zero at rest`() {
        assertEquals(0.0, SensorRules.valueOf(SensorChannel.VIBRATION, 0.0, 0.0, SensorRules.GRAVITY), 1e-9)
        assertEquals(5.0, SensorRules.valueOf(SensorChannel.ROTATION, 3.0, 4.0, 0.0), 1e-9)
        assertEquals(22.5, SensorRules.valueOf(SensorChannel.ROOM_TEMP, 22.5), 1e-9)
    }

    @Test
    fun `level depends on threshold direction`() {
        assertEquals(SensorLevel.NORMAL, SensorRules.level(SensorChannel.VIBRATION, 1.0, 2.0))
        assertEquals(SensorLevel.WARNING, SensorRules.level(SensorChannel.VIBRATION, 1.8, 2.0))
        assertEquals(SensorLevel.ALARM, SensorRules.level(SensorChannel.VIBRATION, 2.0, 2.0))
        assertEquals(SensorLevel.ALARM, SensorRules.level(SensorChannel.LIGHT, 30.0, 50.0))
        assertEquals(SensorLevel.NORMAL, SensorRules.level(SensorChannel.LIGHT, 500.0, 50.0))
        assertEquals(SensorLevel.UNKNOWN, SensorRules.level(SensorChannel.LIGHT, null, 50.0))
    }

    @Test
    fun `invalid samples are counted but not shown`() {
        val stats = listOf(1.0, Double.NaN, 999.0, 2.0).fold(ChannelStats()) { s, v -> s.accept(SensorSample(SensorChannel.VIBRATION, v)) }
        assertEquals(2, stats.count)
        assertEquals(2, stats.rejected)
        assertEquals(1.3, stats.last!!, 1e-9) // 0,3 · 2 + 0,7 · 1
        assertEquals(1.0, stats.min!!, 1e-9)
    }

    @Test
    fun `history is limited`() {
        val stats = (1..200).fold(ChannelStats()) { s, v -> s.accept(SensorSample(SensorChannel.LIGHT, v.toDouble())) }
        assertEquals(ChannelStats.HISTORY, stats.history.size)
        assertEquals(200.0, stats.history.last(), 1e-9)
    }

    @Test
    fun `cpu percent is calculated from two samples`() {
        val a = CpuSample(1000, 10_000, 4, 20)
        assertEquals(25.0, ResourceMath.cpuPercent(a, CpuSample(2000, 11_000, 4, 20)), 1e-9)
        assertEquals(0.0, ResourceMath.cpuPercent(a, a), 1e-9)
    }

    @Test
    fun `rates and levels handle edge cases`() {
        assertEquals(500.0, ResourceMath.rate(1000, 1500, 1000), 1e-9)
        assertEquals(0.0, ResourceMath.rate(1500, 1000, 1000), 1e-9)
        assertEquals(ResourceLevel.WARN, ResourceMath.level(75.0, 70))
        assertEquals(ResourceLevel.CRITICAL, ResourceMath.level(97.0, 70))
        assertEquals(ResourceLevel.CRITICAL, ResourceMath.batteryLevel(8, false))
        assertEquals(ResourceLevel.OK, ResourceMath.batteryLevel(8, true))
    }

    @Test
    fun `saver slows polling on low battery`() {
        val low = BatterySample(15, false, 25.0, 3.7)
        assertEquals(3000L, ResourceMath.period(1000, true, low))
        assertEquals(1000L, ResourceMath.period(1000, false, low))
        assertEquals(1000L, ResourceMath.period(1000, true, low.copy(charging = true)))
    }

    @Test
    fun `maintenance finds overdue units only`() {
        val now = Fixtures.NOW
        val fresh = Fixtures.genset().copy(servicedAt = now - 119 * DAY_MS)
        val old = Fixtures.ups().copy(servicedAt = now - 121 * DAY_MS)
        val unknown = Fixtures.genset().copy(servicedAt = 0)
        assertEquals(listOf(old), MaintenanceRules.overdue(listOf(fresh, old, unknown), now))
        assertTrue(MaintenanceRules.overdue(emptyList(), now).isEmpty())
        assertFalse(MaintenanceRules.overdue(listOf(fresh), now).any())
    }
}
