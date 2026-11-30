package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.data.files.CsvCodec
import ua.kpi.tv32.reservecontrol.data.files.ExportFormat
import ua.kpi.tv32.reservecontrol.data.files.FileType
import ua.kpi.tv32.reservecontrol.data.files.ImageOptimizer
import ua.kpi.tv32.reservecontrol.data.files.JournalCodec
import ua.kpi.tv32.reservecontrol.data.files.JsonCodec
import ua.kpi.tv32.reservecontrol.data.files.ReportStore
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.report.PageBreaker
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import ua.kpi.tv32.reservecontrol.domain.report.ReportRequest
import ua.kpi.tv32.reservecontrol.domain.report.ReportRules
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class FilesAndReportTest {
    private val events = listOf(
        Fixtures.event(0, startedAt = Fixtures.at(2026, 11, 29, 8, 30), note = "Обрив \"фази B\", кабель; 10 кВ\nдругий рядок"),
        Fixtures.event(0, "F-02", Fixtures.at(2026, 11, 28, 1, 5), 12, SupplySource.UPS, status = OutageStatus.FAILED, remoteId = "SCADA-7"),
    )

    @Test
    fun `csv and json keep every field`() {
        ExportFormat.entries.forEach { format ->
            val parsed = JournalCodec.decode(JournalCodec.encode(events, format))
            assertEquals(format.name, events, parsed.events)
            assertTrue(parsed.issues.isEmpty())
        }
    }

    @Test
    fun `csv from Excel with semicolons and any column order`() {
        val text = "\uFEFFstart;facility_id;cause;source;load_kw;duration_min\r\n2026-11-29T10:00;F-01;SCHEDULE;GENSET;45,5;30\r\n"
        val event = CsvCodec.decode(text).events.single()
        assertEquals(45.5, event.loadKw, 1e-9)
        assertEquals(OutageStatus.OK, event.status)
    }

    @Test
    fun `broken rows are reported with line numbers`() {
        val text = """
            facility_id,start,duration_min,source,cause,load_kw
            F-01,2026-11-29T10:00,30,GENSET,SCHEDULE,40
            F-01,29.11.2026,30,GENSET,SCHEDULE,40
            F-01,2026-11-29T10:00,-5,GENSET,SCHEDULE,40
            F-01,2026-11-29T10:00,30,GRID,SCHEDULE,40
            F-01,2026-11-29T10:00,30,GENSET,WIND,40
        """.trimIndent()
        val result = CsvCodec.decode(text)
        assertEquals(1, result.events.size)
        assertEquals(listOf(3, 4, 5, 6), result.issues.map { it.line })
    }

    @Test
    fun `missing columns and empty file are explained`() {
        assertEquals("Файл порожній", CsvCodec.decode("").issues.single().message)
        assertTrue(CsvCodec.decode("a,b\n1,2").issues.single().message.contains("facility_id"))
    }

    @Test
    fun `json errors do not throw`() {
        assertEquals("Некоректний JSON", JsonCodec.decode("{oops").issues.single().message)
        assertTrue(JsonCodec.decode("""{"version":9,"events":[]}""").issues.single().message.contains("версії 9"))
        assertEquals(2, JsonCodec.decode("""{"events":[{"facility_id":"F-01"},{"start":"2026-11-29T10:00"}]}""").issues.size)
    }

    @Test
    fun `file type is detected by signature not extension`() {
        val pdf = "%PDF-1.7".toByteArray()
        assertEquals(FileType.PDF, FileType.detect(pdf, "photo.jpg", "image/jpeg"))
        assertEquals(FileType.JPEG, FileType.detect(byteArrayOf(-1, 0xD8.toByte(), -1, 0), null, null))
        assertEquals(FileType.DOCX, FileType.detect(byteArrayOf(0x50, 0x4B, 3, 4), "акт.docx", null))
        assertNull(FileType.detect(byteArrayOf(0x50, 0x4B, 3, 4), "архів.zip", null))
        assertNull(FileType.detect("MZ".toByteArray(), "паспорт.pdf", "application/pdf"))
    }

    @Test
    fun `image size is reduced with proportions`() {
        assertEquals(2048 to 1536, ImageOptimizer.fit(4000, 3000, 2048))
        assertEquals(800 to 600, ImageOptimizer.fit(800, 600, 2048))
        assertEquals(1, ImageOptimizer.sampleSize(4000, 3000, 2048))
        assertEquals(4, ImageOptimizer.sampleSize(9000, 3000, 2048))
    }

    private fun data(events: List<ua.kpi.tv32.reservecontrol.domain.model.OutageEvent>) = ReportData.build(
        ReportRequest("Звіт", "ПІБ", JournalAnalytics.range(PeriodPreset.MONTH, Fixtures.NOW, events)),
        listOf(Fixtures.site()), events, emptyList(), Fixtures.NOW,
    )

    @Test
    fun `report takes only selected sites and period`() {
        val d = data(events + Fixtures.event(startedAt = Fixtures.at(2026, 9, 1)))
        assertEquals(1, d.events.size) // F-02 немає у звіті, вересень поза періодом
        assertEquals(30, d.days)
        assertEquals(30, d.buckets.size)
    }

    @Test
    fun `conclusions describe failures fuel and tests`() {
        val text = ReportRules.conclusions(data(listOf(events[0], events[0].copy(status = OutageStatus.FAILED), events[0].copy(status = OutageStatus.DELAYED)))).joinToString("\n")
        assertTrue(text.contains("збоїв АВР: 1"))
        assertTrue(text.contains("затримкою: 1"))
        assertTrue(text.contains("долити 104 л"))
        assertTrue(text.contains("Випробувань АВР 0 із 5"))
        assertTrue(ReportRules.conclusions(data(emptyList())).first().contains("не зафіксовано"))
    }

    @Test
    fun `table rows are split between pages`() {
        assertEquals(listOf(listOf(0, 1), listOf(2, 3, 4), listOf(5)), PageBreaker.paginate(List(6) { 10f }, 30f, 40f, 10f))
        assertEquals(listOf(emptyList(), listOf(0)), PageBreaker.paginate(listOf(10f), 15f, 40f, 10f))
    }

    @Test
    fun `report file name is safe`() {
        assertEquals("ЦОД_«Енергохаб»_1", ReportStore.safeName("ЦОД «Енергохаб» / 1"))
        assertEquals("Звіт", ReportStore.safeName("  ***  "))
        assertEquals("20261130_120000", TimeText.fileStamp(Fixtures.NOW))
    }
}
