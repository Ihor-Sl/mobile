package com.example.myapplication.unit

import com.example.myapplication.pw25.domain.AutonomyCalculator
import com.example.myapplication.pw25.domain.AutonomyField
import com.example.myapplication.pw25.domain.AutonomyForm
import com.example.myapplication.pw25.domain.AutonomyInput
import com.example.myapplication.pw25.domain.OutageSlot
import com.example.myapplication.pw26.domain.BatterySample
import com.example.myapplication.pw26.domain.CpuSample
import com.example.myapplication.pw26.domain.Level
import com.example.myapplication.pw26.domain.MemorySample
import com.example.myapplication.pw26.domain.ResourceMath
import com.example.myapplication.pw26.domain.StorageSample
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ПЗ 25 · калькулятор автономності: типовий розрахунок (перевіряється вручну у звіті)
 * та граничні випадки введення.
 */
class AutonomyCalculatorTest {
    private val typical = AutonomyInput(180.0, 40.0, 100.0, 80.0, 94.0, 1000.0, 24.0)

    @Test
    fun typicalHospitalBackup() {
        val r = AutonomyCalculator.calculate(typical)
        assertEquals(32.0, r.batteryUsableKwh, 1e-9) // 40 · (100 − 20) %
        assertEquals(0.16711, r.batteryHours, 1e-5) // 32 · 0,94 / 180
        assertEquals(49.2, r.fuelPerHour, 1e-9) // 180 · (0,24 + 6/180)
        assertEquals(20.325, r.gensetHours, 1e-3) // 1000 / 49,2
        assertEquals(20.492, r.totalHours, 1e-3)
        assertFalse(r.meetsTarget)
        assertEquals(172.58, r.fuelShortageL, 0.01) // (24 − 0,167) · 49,2 − 1000
        assertEquals("20 год 30 хв", AutonomyCalculator.formatHours(r.totalHours))
    }

    @Test
    fun enoughFuelMeansNoShortage() {
        val r = AutonomyCalculator.calculate(typical.copy(fuelL = 1200.0))
        assertTrue(r.meetsTarget)
        assertEquals(0.0, r.fuelShortageL, 0.0)
    }

    @Test
    fun dischargedBatteryBelowMinimumGivesZeroNotNegative() {
        val r = AutonomyCalculator.calculate(typical.copy(socPercent = 15.0)) // мінімум 20 %
        assertEquals(0.0, r.batteryUsableKwh, 0.0)
        assertEquals(0.0, r.batteryHours, 0.0)
    }

    @Test
    fun noBatteryAndNoFuel() {
        val r = AutonomyCalculator.calculate(typical.copy(batteryKwh = 0.0, fuelL = 0.0))
        assertEquals(0.0, r.totalHours, 0.0)
        assertEquals(24 * 49.2, r.fuelShortageL, 1e-9)
    }

    @Test
    fun parserAcceptsCommaAndSpaces() {
        val (input, errors) = AutonomyCalculator.parse(AutonomyForm(load = " 182,5 ", fuel = "1 000"))
        assertTrue(errors.isEmpty())
        assertEquals(182.5, input!!.loadKw, 0.0)
        assertEquals(1000.0, input.fuelL, 0.0)
    }

    @Test
    fun parserRejectsEdgeCasesPerField() {
        val (input, errors) = AutonomyCalculator.parse(
            AutonomyForm(load = "0", battery = "-1", soc = "120", dod = "abc", efficiency = "30", fuel = "NaN", target = "Infinity"),
        )
        assertNull(input)
        assertEquals(AutonomyField.entries.toSet(), errors.keys)
        assertEquals("Від 0,1 до 2000 кВт", errors[AutonomyField.LOAD])
        assertEquals("Від 0 до 100 %", errors[AutonomyField.SOC])
        assertEquals("Введіть число", errors[AutonomyField.DOD])
        assertEquals("Введіть число", errors[AutonomyField.FUEL])
    }

    @Test
    fun emptyFieldIsAnError() {
        val (_, errors) = AutonomyCalculator.parse(AutonomyForm(load = ""))
        assertEquals(setOf(AutonomyField.LOAD), errors.keys)
    }

    @Test
    fun coverageOfForecastOutages() {
        val r = AutonomyCalculator.calculate(typical)
        val slots = listOf(OutageSlot(LocalTime.of(18, 0), 180), OutageSlot(LocalTime.of(8, 0), 240))
        val c = AutonomyCalculator.coverage(r, slots)
        assertEquals(LocalTime.of(8, 0), c.slots.first().start)
        assertEquals(7.0, c.totalHours, 1e-9)
        assertEquals(4.0, c.longestHours, 1e-9)
        assertEquals(344.4, c.fuelNeededL, 1e-9) // 7 · 49,2
        assertTrue(c.enoughFuel && c.longestCovered)
        val dry = AutonomyCalculator.coverage(AutonomyCalculator.calculate(typical.copy(fuelL = 100.0)), slots)
        assertFalse(dry.enoughFuel)
        assertFalse(dry.longestCovered)
    }

    @Test
    fun formatHoursRoundsToMinutes() {
        assertEquals("0 год 00 хв", AutonomyCalculator.formatHours(0.0))
        assertEquals("1 год 05 хв", AutonomyCalculator.formatHours(1 + 5 / 60.0))
        assertEquals("2 год 00 хв", AutonomyCalculator.formatHours(1.9999))
    }
}

/** ПЗ 25 · формули моніторингу ресурсів (ПЗ 26). */
class ResourceMathTest {

    @Test
    fun cpuPercentIsShareOfAllCores() {
        val prev = CpuSample(processCpuMs = 1_000, elapsedMs = 10_000, cores = 4, threads = 30)
        val cur = CpuSample(processCpuMs = 1_800, elapsedMs = 11_000, cores = 4, threads = 31)
        assertEquals(20.0, ResourceMath.cpuPercent(prev, cur), 1e-9) // 800 мс / (1000 мс · 4 ядра)
        assertEquals(0.0, ResourceMath.cpuPercent(cur, cur), 0.0) // dt = 0
        assertEquals(100.0, ResourceMath.cpuPercent(prev, cur.copy(processCpuMs = 9_000)), 0.0) // обмеження 100 %
    }

    @Test
    fun rateHandlesCounterReset() {
        assertEquals(2048.0, ResourceMath.rate(1_000, 3_048, 1_000), 1e-9)
        assertEquals(0.0, ResourceMath.rate(5_000, 100, 1_000), 0.0)
        assertEquals(0.0, ResourceMath.rate(0, 100, 0), 0.0)
    }

    @Test
    fun memoryAndStoragePercents() {
        val m = MemorySample(totalBytes = 4_000, availableBytes = 1_000, thresholdBytes = 200, lowMemory = false, heapUsedBytes = 64, heapMaxBytes = 256)
        assertEquals(75.0, m.usedPercent, 1e-9)
        assertEquals(25.0, m.heapPercent, 1e-9)
        val s = StorageSample(1_000, 250, mapOf("Журнал" to 10L, "Звіти" to 30L))
        assertEquals(75.0, s.usedPercent, 1e-9)
        assertEquals(40L, s.appTotal)
        assertEquals(0.0, ResourceMath.percent(5, 0), 0.0)
    }

    @Test
    fun levelsUseConfiguredThresholds() {
        assertEquals(Level.OK, ResourceMath.level(69.9, warn = 70))
        assertEquals(Level.WARN, ResourceMath.level(70.0, warn = 70))
        assertEquals(Level.CRITICAL, ResourceMath.level(95.0, warn = 70))
        assertEquals(Level.CRITICAL, ResourceMath.level(100.0, warn = 90)) // критичний поріг не більше 100
        assertEquals(Level.CRITICAL, ResourceMath.batteryLevel(8, charging = false))
        assertEquals(Level.WARN, ResourceMath.batteryLevel(20, charging = false))
        assertEquals(Level.OK, ResourceMath.batteryLevel(8, charging = true))
    }

    @Test
    fun adaptiveSaverSlowsPollingOnLowBattery() {
        val low = BatterySample(15, charging = false, plugged = "не підключено", temperatureC = 30.0, voltageV = 3.7, currentMa = null, health = "добрий")
        assertTrue(ResourceMath.saverActive(low, enabled = true))
        assertFalse(ResourceMath.saverActive(low, enabled = false))
        assertFalse(ResourceMath.saverActive(low.copy(charging = true), enabled = true))
        assertFalse(ResourceMath.saverActive(null, enabled = true))
        assertEquals(3_000L, ResourceMath.effectivePeriod(1_000, saver = true))
        assertEquals(1_000L, ResourceMath.effectivePeriod(1_000, saver = false))
    }

    @Test
    fun historyKeepsLastPoints() {
        var h = emptyList<Int>()
        repeat(100) { h = ResourceMath.append(h, it) }
        assertEquals(ResourceMath.HISTORY, h.size)
        assertEquals(99, h.last())
        assertNotNull(h.first())
        assertEquals(40, h.first())
    }
}
