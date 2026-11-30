package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.data.sample.SampleData
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyInterval
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyMath
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.JournalQuery
import ua.kpi.tv32.reservecontrol.domain.calc.JournalSort
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class JournalAndEnergyTest {
    private val now = Fixtures.NOW
    private val events = listOf(
        Fixtures.event(1, startedAt = Fixtures.at(2026, 11, 30, 8), minutes = 90, load = 100.0, fuel = 48.8),
        Fixtures.event(2, "F-02", Fixtures.at(2026, 11, 28, 23, 0), 120, SupplySource.UPS, note = "кабель"),
        Fixtures.event(3, startedAt = Fixtures.at(2026, 11, 10, 10), minutes = 30, cause = OutageCause.TEST, status = OutageStatus.DELAYED),
        Fixtures.event(4, startedAt = Fixtures.at(2026, 8, 1, 10), minutes = 600, status = OutageStatus.FAILED),
    )

    @Test
    fun `period filter includes today and excludes older days`() {
        fun ids(preset: PeriodPreset) = JournalAnalytics.filter(events, JournalQuery(preset = preset), now).map { it.id }
        assertEquals(listOf(1L, 2L), ids(PeriodPreset.WEEK))
        assertEquals(listOf(1L, 2L, 3L), ids(PeriodPreset.MONTH))
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(PeriodPreset.ALL))
    }

    @Test
    fun `filters are combined`() {
        val all = JournalQuery(preset = PeriodPreset.ALL)
        fun ids(q: JournalQuery) = JournalAnalytics.filter(events, q, now) { if (it == "F-02") "Насосна" else "Лікарня" }.map { it.id }
        assertEquals(listOf(2L), ids(all.copy(text = "насос")))
        assertEquals(listOf(2L), ids(all.copy(text = "КАБЕЛЬ")))
        assertEquals(listOf(3L, 4L), ids(all.copy(problemsOnly = true)))
        assertEquals(listOf(3L), ids(all.copy(causes = setOf(OutageCause.TEST), facilityId = "F-01")))
        assertEquals(listOf(4L, 2L, 1L, 3L), ids(all.copy(sort = JournalSort.DURATION)))
        assertEquals(1, all.copy(problemsOnly = true).activeFilters)
    }

    @Test
    fun `statistics sum durations energy and fuel`() {
        val s = JournalAnalytics.stats(events.take(2))
        assertEquals(2, s.count)
        assertEquals(3.5, s.hours, 1e-9)
        assertEquals(150.0 + 200.0, s.energyKwh, 1e-9) // 100 кВт · 1,5 год + 100 кВт · 2 год
        assertEquals(48.8, s.fuelL, 1e-9)
        assertEquals(105.0, s.averageMin, 1e-9)
        assertEquals(2L, s.longest!!.id)
        assertEquals(2.0, s.hoursBySource.getValue(SupplySource.UPS), 1e-9)
        assertNull(JournalAnalytics.stats(emptyList()).longest)
    }

    @Test
    fun `outage over midnight is split between days`() {
        val parts = JournalAnalytics.splitByDay(events[1])
        assertEquals(listOf(60.0, 60.0), parts.map { it.second })
        assertEquals(listOf(Fixtures.at(2026, 11, 28), Fixtures.at(2026, 11, 29)), parts.map { it.first })
    }

    @Test
    fun `daily buckets cover the whole period including empty days`() {
        val period = JournalAnalytics.range(PeriodPreset.WEEK, now, events)
        val buckets = JournalAnalytics.buckets(events, period)
        assertEquals(7, buckets.size)
        assertEquals("24.11", buckets.first().label)
        assertEquals("30.11", buckets.last().label)
        assertEquals(1.5, buckets.last().totalHours, 1e-9)
        assertEquals(1.0, buckets[4].totalHours, 1e-9)
        assertEquals(0.0, buckets[0].totalHours, 1e-9)
    }

    @Test
    fun `long period is grouped by weeks without losing hours`() {
        val period = JournalAnalytics.range(PeriodPreset.ALL, now, events)
        val buckets = JournalAnalytics.buckets(events, period)
        assertTrue(buckets.all { TimeText.isMonday(it.start) })
        assertEquals(events.sumOf { it.durationMin } / 60.0, buckets.sumOf { it.totalHours }, 1e-6)
    }

    @Test
    fun `availability ignores planned tests`() {
        val day = TimeText.startOfDay(now) until TimeText.addDays(TimeText.startOfDay(now), 1)
        val outage = Fixtures.event(minutes = 144)                           // 10 % доби
        val test = Fixtures.event(minutes = 600, cause = OutageCause.TEST)
        assertEquals(90.0, JournalAnalytics.availability(listOf(outage, test), day, 1), 1e-9)
        assertEquals(95.0, JournalAnalytics.availability(listOf(outage), day, 2), 1e-9)
    }

    @Test
    fun `business rules reject impossible events`() {
        assertTrue(Fixtures.event().problems().isEmpty())
        assertEquals(1, Fixtures.event(minutes = 0).problems().size)
        assertTrue(Fixtures.event(load = -1.0).problems().isNotEmpty())
        assertTrue(Fixtures.event(source = SupplySource.UPS).copy(fuelL = 5.0).problems().single().contains("ДГУ"))
        assertTrue(Fixtures.event(note = "x".repeat(201)).problems().isNotEmpty())
    }

    @Test
    fun `energy buckets have fixed count and sum hours`() {
        // Arrange: 24 год по 10 кВт·год, з них 2 год від ДГУ
        val end = TimeText.startOfHour(now)
        val hours = (0 until 24).map { i -> EnergyHour(end - i * HOUR_MS, if (i < 2) 0.0 else 10.0, if (i < 2) 10.0 else 0.0, 0.0) }
        // Act
        val day = EnergyMath.buckets(hours, EnergyInterval.DAY, now)
        val week = EnergyMath.buckets(hours, EnergyInterval.WEEK, now)
        val stats = EnergyMath.stats(day)!!
        // Assert
        assertEquals(24, day.size)
        assertEquals(28, week.size)
        assertEquals(240.0, stats.total, 1e-9)
        assertEquals(20.0 / 240 * 100, stats.reserveShare, 1e-9)
        assertEquals(10.0, stats.average, 1e-9)
        assertNull(EnergyMath.stats(EnergyMath.buckets(emptyList(), EnergyInterval.DAY, now)))
    }

    @Test
    fun `moving average smooths only available values`() {
        assertEquals(listOf(3.0, 4.5, 6.0, 9.0), EnergyMath.movingAverage(listOf(3.0, 6.0, 9.0, 12.0)))
    }

    @Test
    fun `sample journal is valid and deterministic`() {
        val sites = SampleData.sites(now)
        val first = SampleData.journal(sites, now)
        assertEquals(first, SampleData.journal(sites, now))
        assertTrue(first.size > 300)
        assertTrue(first.all { it.problems().isEmpty() && it.startedAt < now })
        // Відключення одного об'єкта не перекриваються в межах доби
        first.groupBy { it.facilityId }.values.forEach { list ->
            list.sortedBy { it.startedAt }.zipWithNext().forEach { (a, b) ->
                if (TimeText.startOfDay(a.startedAt) == TimeText.startOfDay(b.startedAt)) assertTrue(a.endedAt <= b.startedAt)
            }
        }
    }

    @Test
    fun `sample schedule has valid windows for every queue`() {
        val queues = SampleData.schedule("2026-11-30")
        assertEquals(12, queues.size)
        assertTrue(queues.all { q -> q.windows.isNotEmpty() && q.windows.all { it.fromH in 0..23 && it.toH in (it.fromH + 1)..24 } })
        assertEquals(queues, SampleData.schedule("2026-11-30"))
    }
}
