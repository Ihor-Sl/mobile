package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyCalculator
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyInput
import ua.kpi.tv32.reservecontrol.domain.calc.BatteryModel
import ua.kpi.tv32.reservecontrol.domain.calc.Coverage
import ua.kpi.tv32.reservecontrol.domain.calc.FuelModel
import ua.kpi.tv32.reservecontrol.domain.calc.OutagePlanner
import ua.kpi.tv32.reservecontrol.domain.calc.PowerMode
import ua.kpi.tv32.reservecontrol.domain.calc.PowerModeAdvisor
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.QueueSchedule
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class AutonomyTest {
    private val base = AutonomyInput(
        loadKw = 100.0, batteryKwh = 100.0, socPercent = 100.0, efficiencyPercent = 100.0,
        gensetKw = 200.0, fuelL = 650.0, fullLoadLph = 50.0, targetHours = 24.0,
    )

    @Test
    fun `fuel consumption grows linearly from idle to full load`() {
        assertEquals(15.0, FuelModel.consumptionLph(50.0, 0.0, 200.0), 1e-9)   // 30 % на холостому ході
        assertEquals(32.5, FuelModel.consumptionLph(50.0, 100.0, 200.0), 1e-9) // 0,3 + 0,7 · 0,5 = 0,65
        assertEquals(50.0, FuelModel.consumptionLph(50.0, 200.0, 200.0), 1e-9)
        assertEquals(50.0, FuelModel.consumptionLph(50.0, 300.0, 200.0), 1e-9) // перевантаження обмежене
        assertEquals(0.0, FuelModel.consumptionLph(50.0, 10.0, 0.0), 1e-9)
    }

    @Test
    fun `genset phase is followed by battery phase`() {
        // Arrange: 650 л / 32,5 л/год = 20 год; 100 · 0,8 / 100 = 0,8 год
        // Act
        val result = AutonomyCalculator.calculate(base)
        // Assert
        assertEquals(20.0, result.gensetHours, 1e-9)
        assertEquals(0.8, result.batteryHours, 1e-9)
        assertEquals(20.8, result.totalHours, 1e-9)
        assertFalse(result.meetsTarget)
        assertEquals(50.0, result.gensetLoadPercent, 1e-9)
    }

    @Test
    fun `fuel shortage covers exactly the missing time`() {
        // Act: бракує 24 − 20,8 = 3,2 год · 32,5 л/год = 104 л
        val shortage = AutonomyCalculator.calculate(base).fuelShortageL!!
        // Assert
        assertEquals(104.0, shortage, 1e-9)
        val refueled = AutonomyCalculator.calculate(base.copy(fuelL = base.fuelL + shortage))
        assertEquals(24.0, refueled.totalHours, 1e-9)
        assertTrue(refueled.meetsTarget)
    }

    @Test
    fun `overloaded genset drains the battery until it is empty`() {
        // Arrange: ДГУ 80 кВт, навантаження 100 кВт, дефіцит 20 кВт; 80 кВт·год / 20 = 4 год
        val result = AutonomyCalculator.calculate(base.copy(gensetKw = 80.0))
        // Assert
        assertTrue(result.overloaded)
        assertEquals(4.0, result.gensetHours, 1e-9)
        assertEquals(0.0, result.batteryHours, 1e-9)
        assertNull("паливом дефіцит потужності не покрити", result.fuelShortageL)
    }

    @Test
    fun `without genset only battery works`() {
        val result = AutonomyCalculator.calculate(base.copy(gensetKw = 0.0))
        assertEquals(0.0, result.gensetHours, 1e-9)
        assertEquals(0.8, result.totalHours, 1e-9)
        assertEquals(0.0, result.fuelRateLph, 1e-9)
    }

    @Test
    fun `battery below reserve gives no energy`() {
        assertEquals(0.0, BatteryModel.usableKwh(100.0, 20.0, 94.0), 1e-9)
        assertEquals(0.0, BatteryModel.usableKwh(100.0, 5.0, 94.0), 1e-9)
        assertEquals(56.4, BatteryModel.usableKwh(100.0, 80.0, 94.0), 1e-9)
    }

    @Test
    fun `cold reduces capacity but not below sixty percent`() {
        assertEquals(1.0, BatteryModel.temperatureFactor(25.0), 1e-9)
        assertEquals(1.0, BatteryModel.temperatureFactor(40.0), 1e-9)
        assertEquals(0.8, BatteryModel.temperatureFactor(0.0), 1e-9)
        assertEquals(0.6, BatteryModel.temperatureFactor(-40.0), 1e-9)
        assertEquals(0.64, AutonomyCalculator.calculate(base.copy(temperatureC = 0.0)).batteryHours, 1e-9)
    }

    @Test
    fun `profile starts at current levels and ends at reserve`() {
        val profile = AutonomyCalculator.calculate(base).profile
        assertEquals(100.0, profile.first().batteryPercent, 1e-9)
        assertEquals(100.0, profile.first().fuelPercent, 1e-9)
        assertEquals(20.0, profile.last().batteryPercent, 1e-6)
        assertEquals(0.0, profile.last().fuelPercent, 1e-6)
        assertTrue("має бути точка зламу в кінці роботи ДГУ", profile.any { kotlin.math.abs(it.timeHours - 20.0) < 1e-9 })
        assertTrue(profile.zipWithNext().all { (a, b) -> a.timeHours <= b.timeHours && a.batteryPercent >= b.batteryPercent })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zero load is not allowed`() {
        AutonomyCalculator.calculate(base.copy(loadKw = 0.0))
    }

    @Test
    fun `readiness compares autonomy with category requirement`() {
        // 20,8 год: особлива група (24 год) — увага, I категорія (12 год) — норма
        assertEquals(Readiness.LIMITED, ReserveAssessor.assess(Fixtures.site()).readiness)
        val first = Fixtures.site(Fixtures.facility(category = ReliabilityCategory.FIRST))
        assertEquals(Readiness.READY, ReserveAssessor.assess(first).readiness)
        val low = Fixtures.site(genset = Fixtures.genset(fuel = 65.0)) // 2 + 0,8 год
        assertEquals(Readiness.CRITICAL, ReserveAssessor.assess(low).readiness)
    }

    @Test
    fun `fault makes site critical and genset unavailable`() {
        val a = ReserveAssessor.assess(Fixtures.site(Fixtures.facility(status = PowerStatus.FAULT)))
        assertEquals(Readiness.CRITICAL, a.readiness)
        assertEquals(0.0, a.gensetHours, 1e-9)
        assertTrue(a.recommendations.first().contains("несправність"))
    }

    @Test
    fun `weak genset works with load shedding`() {
        // ДГУ 70 кВт не несе 100 кВт, але несе критичні 50 кВт
        val site = Fixtures.site(genset = Fixtures.genset(rated = 70.0))
        val a = ReserveAssessor.assess(site)
        assertTrue(a.shedding)
        assertEquals(50.0, a.loadKw, 1e-9)
        // 50 · (0,3 + 0,7 · 50/70) = 40 л/год
        assertEquals(40.0, a.fuelRateLph, 1e-9)
        assertEquals(650.0 / 40.0, a.gensetHours, 1e-9)
    }

    @Test
    fun `recommended fuel is limited by free tank volume`() {
        // Бак 700 л, є 650 л: потрібно 104 л, але вільно лише 50 л
        val a = ReserveAssessor.assess(Fixtures.site(genset = Fixtures.genset(tank = 700.0)))
        assertEquals(50.0, a.fuelToAddL, 1e-9)
        assertTrue(a.recommendations.any { it.contains("Бак замалий") && it.contains("54 л") })
    }

    @Test
    fun `summary counts every readiness level`() {
        val items = listOf(Fixtures.site(), Fixtures.site(genset = Fixtures.genset(fuel = 0.0)), Fixtures.site(genset = Fixtures.genset(fuel = 900.0)))
        val s = ReserveAssessor.summarize(items.map { ReserveAssessor.assess(it) })
        assertEquals(listOf(1, 1, 1, 3), listOf(s.ready, s.limited, s.critical, s.total))
    }

    @Test
    fun `power modes report coverage and level`() {
        val modes = PowerModeAdvisor.evaluate(Fixtures.site(), 100.0).associateBy { it.mode }
        assertEquals(80.0, modes.getValue(PowerMode.GRID).utilizationPercent, 1e-9)
        assertEquals(50.0, modes.getValue(PowerMode.UPS).coveragePercent, 1e-9)
        assertEquals(AlarmLevel.WARNING, modes.getValue(PowerMode.UPS).level)
        assertEquals(AlarmLevel.NORMAL, modes.getValue(PowerMode.GENSET).level)
        val noGenset = PowerModeAdvisor.evaluate(Fixtures.site(genset = null), 100.0).first { it.mode == PowerMode.GENSET }
        assertEquals("Джерело не встановлено", noGenset.comment)
        assertEquals("< 10 мс", PowerModeAdvisor.transferText(0.005))
        assertEquals("15 с", PowerModeAdvisor.transferText(15.0))
    }

    @Test
    fun `outage plan applies safety factor`() {
        // Автономність 20,8 год; 13 год · 1,5 = 19,5 — забезпечено; 14 · 1,5 = 21 — на межі; 21 — не вистачить
        fun coverage(hours: Int) = OutagePlanner.forecast(Fixtures.site(), listOf(OutageWindow(0, hours))).coverage
        assertEquals(Coverage.SECURED, coverage(13))
        assertEquals(Coverage.AT_RISK, coverage(14))
        assertEquals(Coverage.SHORTAGE, coverage(21))
    }

    @Test
    fun `plan matches site queue and puts problems first`() {
        // Arrange
        val ok = Fixtures.site(Fixtures.facility(id = "A", queue = "1.1"))
        val bad = Fixtures.site(Fixtures.facility(id = "B", queue = "2.1"), genset = null)
        val schedule = DaySchedule("2026-11-30", listOf(QueueSchedule("2.1", listOf(OutageWindow(4, 8), OutageWindow(16, 20)))), 0)
        // Act
        val plan = OutagePlanner.plan(listOf(ok, bad), schedule)
        // Assert
        assertEquals(listOf("B", "A"), plan.map { it.site.id })
        assertEquals(8.0, plan.first().requiredH, 1e-9)
        assertEquals(4, plan.first().longestH)
        assertEquals(0.0, plan.last().requiredH, 1e-9)
        val summary = OutagePlanner.summarize(plan)
        assertEquals(1, summary.shortage)
        assertEquals(8, summary.maxOutageH)
    }
}
