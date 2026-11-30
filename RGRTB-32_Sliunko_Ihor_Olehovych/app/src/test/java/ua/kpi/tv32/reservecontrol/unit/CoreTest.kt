package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.text.enumOr
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.formatBytes
import ua.kpi.tv32.reservecontrol.core.text.grouped
import ua.kpi.tv32.reservecontrol.core.text.parseNumber
import ua.kpi.tv32.reservecontrol.core.text.toggled
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.MINUTE_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class CoreTest {

    @Test
    fun `date round trip keeps the same moment`() {
        // Arrange
        val moment = Fixtures.at(2026, 2, 28, 23, 45)
        // Act
        val parsed = TimeText.parseDateTime(TimeText.dateTime(moment))
        // Assert
        assertEquals(moment, parsed)
        assertEquals(moment, TimeText.parseIso(TimeText.iso(moment)))
    }

    @Test
    fun `impossible or incomplete dates are rejected`() {
        assertNull(TimeText.parseDate("31.11.2026"))
        assertNull(TimeText.parseDate("1.2.26"))
        assertNull(TimeText.parseDateTime("30.11.2026 25:00"))
        assertNull(TimeText.parseIso("2026-11-30 10:00"))
    }

    @Test
    fun `week starts on Monday`() {
        // 30.11.2026 — понеділок
        assertTrue(TimeText.isMonday(Fixtures.NOW))
        assertEquals(Fixtures.at(2026, 11, 30), TimeText.startOfWeek(Fixtures.NOW))
        assertEquals(Fixtures.at(2026, 11, 30), TimeText.startOfWeek(Fixtures.at(2026, 12, 6, 23, 59)))
    }

    @Test
    fun `calendar days survive daylight saving changes`() {
        // Arrange: перехід на зимовий час 25.10.2026 робить добу 25-годинною (у поясі Києва)
        val before = Fixtures.at(2026, 10, 24, 10)
        // Act
        val after = TimeText.addDays(before, 2)
        // Assert
        assertEquals(Fixtures.at(2026, 10, 26, 10), after)
        assertEquals(2, TimeText.daysBetween(before, after))
    }

    @Test
    fun `hours are shown with rounding to a minute`() {
        assertEquals("20 год 48 хв", TimeText.hours(20.8))
        assertEquals("1 год 00 хв", TimeText.hours(0.9999))
        assertEquals("—", TimeText.hours(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `relative time covers minutes hours and older dates`() {
        val now = Fixtures.NOW
        assertEquals("щойно", TimeText.ago(now - 10_000, now))
        assertEquals("5 хв тому", TimeText.ago(now - 5 * MINUTE_MS, now))
        assertEquals("3 год тому", TimeText.ago(now - 3 * HOUR_MS, now))
        assertEquals("28.11.2026", TimeText.ago(now - 2 * DAY_MS, now))
    }

    @Test
    fun `numbers use decimal comma`() {
        assertEquals("12,5", 12.5.fmt())
        assertEquals("12", 12.0.fmt())
        assertEquals("12,00", 12.0.fixed(2))
        assertEquals("—", Double.NaN.fmt())
        assertEquals("127\u00A0125", 127125.4.grouped())
        assertEquals("-1\u00A0000", (-1000.0).grouped())
        assertEquals("999", 999.0.grouped())
    }

    @Test
    fun `number parser accepts comma and spaces but not garbage`() {
        assertEquals(1234.5, parseNumber(" 1 234,5 ")!!, 1e-9)
        assertNull(parseNumber("12a"))
        assertNull(parseNumber("NaN"))
        assertNull(parseNumber("Infinity"))
        assertNull(parseNumber(""))
    }

    @Test
    fun `helpers work for edge values`() {
        assertEquals("834 Б", formatBytes(834))
        assertEquals("1,5 КБ", formatBytes(1536))
        assertEquals("2,0 МБ", formatBytes(2L * 1024 * 1024))
        assertEquals(setOf(1, 2), setOf(1).toggled(2))
        assertEquals(setOf(1), setOf(1, 2).toggled(2))
        assertEquals(PowerStatus.GRID, enumOr("UNKNOWN", PowerStatus.GRID))
    }
}
