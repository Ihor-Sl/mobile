package com.example.myapplication.unit

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageGenerator
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.journal.io.CsvCodec
import com.example.myapplication.journal.io.JsonCodec
import com.example.myapplication.pw22.domain.FormField
import com.example.myapplication.pw22.domain.JournalAnalytics
import com.example.myapplication.pw22.domain.JournalQuery
import com.example.myapplication.pw22.domain.JournalSort
import com.example.myapplication.pw22.domain.PeriodPreset
import com.example.myapplication.pw22.domain.RecordForm
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal val TODAY: LocalDate = LocalDate.of(2026, 11, 27)

internal fun record(
    id: Int = 1,
    date: LocalDate = TODAY,
    start: String = "10:00",
    minutes: Int = 60,
    source: PowerSource = PowerSource.GENSET,
    cause: OutageCause = OutageCause.SCHEDULE,
    load: Double = 180.0,
    fuel: Double = if (source == PowerSource.GENSET) OutageGenerator.fuelFor(load, minutes) else 0.0,
    status: OutageStatus = OutageStatus.OK,
    note: String = "",
) = OutageRecord(id, date, LocalTime.parse(start), minutes, source, cause, load, fuel, status, note)

/** ПЗ 25 · CSV і JSON журналу (ПЗ 22): запис, читання та обробка помилок. */
class JournalCodecTest {
    private val sample = OutageGenerator().generate(TODAY, 30)

    @Test
    fun generatorIsDeterministicAndValid() {
        assertEquals(sample, OutageGenerator().generate(TODAY, 30))
        assertTrue(sample.isNotEmpty())
        assertTrue(sample.all { it.problems().isEmpty() })
        // Щопонеділковий тестовий пуск ДГУ
        assertTrue(sample.count { it.cause == OutageCause.TEST } >= 4)
    }

    @Test
    fun csvRoundTripKeepsAllRecords() {
        val parsed = CsvCodec.decode(CsvCodec.encode(sample))
        assertEquals(sample, parsed.records)
        assertTrue(parsed.issues.isEmpty())
        assertEquals(0, parsed.rejected)
    }

    @Test
    fun csvEscapesDelimitersQuotesAndNewLines() {
        val tricky = record(note = "Кабель \"ВВГ\", ділянка 2\nповторно")
        val text = CsvCodec.encode(listOf(tricky))
        assertTrue(text.contains("\"Кабель \"\"ВВГ\"\", ділянка 2\nповторно\""))
        assertEquals(tricky, CsvCodec.decode(text).records.single())
    }

    @Test
    fun csvFromExcelWithSemicolonDecimalCommaAndUkrainianLabels() {
        val excel = "id;date;start;duration_min;source;cause;load_kw;fuel_l\r\n" +
            "7;27.11.2026;18:00;120;ДГУ;Графік відключень;182,5;98,4\r\n"
        val r = CsvCodec.decode(excel).records.single()
        assertEquals(LocalDate.of(2026, 11, 27), r.date)
        assertEquals(PowerSource.GENSET, r.source)
        assertEquals(182.5, r.loadKw, 0.0)
        assertEquals(98.4, r.fuelL, 0.0)
        assertEquals(OutageStatus.OK, r.status) // необов'язковий стовпчик
    }

    @Test
    fun csvReportsBadRowsWithLineNumbersAndKeepsGoodOnes() {
        val text = "id,date,start,duration_min,source,cause,load_kw\n" +
            "1,2026-11-27,10:00,60,GENSET,TEST,60\n" +
            "2,2026-13-40,10:00,60,GENSET,TEST,60\n" +
            "3,2026-11-27,10:00,-5,UPS,TEST,60\n" +
            "4,2026-11-27,10:00,60,SOLAR,TEST,60\n" +
            "5,2026-11-27,10:00\n"
        val result = CsvCodec.decode(text)
        assertEquals(1, result.records.size)
        assertEquals(listOf(3, 4, 5, 6), result.issues.map { it.line })
        assertTrue(result.issues[2].message.contains("SOLAR"))
    }

    @Test
    fun nonexistentDottedDateIsRejectedNotClamped() {
        // Регресійний тест: SMART-розбір перетворював 31.11.2026 на 30.11.2026
        val text = "id;date;start;duration_min;source;cause;load_kw\r\n3;31.11.2026;10:00;60;ДГУ;TEST;60\r\n"
        val result = CsvCodec.decode(text)
        assertTrue(result.records.isEmpty())
        assertTrue(result.issues.single().message.startsWith("date: «31.11.2026»"))
        assertEquals(LocalDate.of(2026, 2, 28), CsvCodec.decode(text.replace("31.11", "28.02")).records.single().date)
    }

    @Test
    fun csvWithoutRequiredColumnsOrEmptyIsRejected() {
        assertTrue(CsvCodec.decode("").issues.single().message.contains("порожній"))
        assertTrue(CsvCodec.decode("id,date\n1,2026-11-27\n").issues.single().message.contains("немає стовпчиків"))
        assertTrue(CsvCodec.decode("id,date\n\"1,2026").issues.isNotEmpty()) // незакриті лапки
    }

    @Test
    fun numberFormattingIsLocaleIndependent() {
        assertEquals("180", CsvCodec.number(180.0))
        assertEquals("49.2", CsvCodec.number(49.2))
    }

    @Test
    fun jsonRoundTripAndPlainArrayAccepted() {
        val text = JsonCodec.encode(sample, "Лікарня", "2026-11-27T12:00:00")
        assertTrue(text.contains("\"format\": \"emergency-power-journal\""))
        assertEquals(sample, JsonCodec.decode(text).records)
        val array = "[" + JsonCodec.encodeRecord(sample.first()) + "]"
        assertEquals(sample.first(), JsonCodec.decode(array).records.single())
    }

    @Test
    fun jsonReportsInvalidRecordsAndNewerVersion() {
        val text = """
            {"format":"emergency-power-journal","version":2,"records":[
              {"id":1,"date":"2026-11-27","start":"10:00","duration_min":60,"source":"UPS","cause":"TEST","load_kw":40,"extra":true},
              {"id":2,"date":"2026-02-30","start":"10:00","duration_min":60,"source":"UPS","cause":"TEST","load_kw":40},
              {"id":3,"date":"2026-11-27","start":"10:00","duration_min":60,"source":"UPS","cause":"TEST","load_kw":40,"fuel_l":5}
            ]}
        """.trimIndent()
        val result = JsonCodec.decode(text)
        assertEquals(1, result.records.size) // невідоме поле extra ігнорується
        assertEquals(listOf(0, 2, 3), result.issues.map { it.line })
        assertTrue(result.issues[2].message.contains("паливо витрачає лише ДГУ"))
    }

    @Test
    fun jsonSyntaxErrorIsReportedNotThrown() {
        val result = JsonCodec.decode("{\"records\": [")
        assertTrue(result.records.isEmpty())
        assertTrue(result.issues.single().message.startsWith("синтаксична помилка JSON"))
    }

    @Test
    fun fuelModelDependsOnLoad() {
        assertEquals(0.24 + 6.0 / 40, OutageGenerator.specificFuel(20.0), 1e-12) // мінімальне навантаження 40 кВт
        assertEquals(49.2, 180 * OutageGenerator.specificFuel(180.0), 1e-9)
        assertEquals(98.4, OutageGenerator.fuelFor(180.0, 120), 1e-9)
    }
}

/** ПЗ 25 · аналітика журналу та перевірка форми нового запису. */
class JournalAnalyticsTest {
    private val records = listOf(
        record(1, TODAY.minusDays(1), "23:00", 120, PowerSource.GENSET),
        record(2, TODAY, "10:00", 30, PowerSource.UPS, OutageCause.GRID_FAILURE, 45.0),
        record(3, TODAY.minusDays(10), "09:00", 180, PowerSource.RESERVE, OutageCause.MAINTENANCE, 150.0, status = OutageStatus.DELAYED),
    )

    @Test
    fun presetsGiveInclusiveRanges() {
        assertEquals(TODAY.minusDays(6) to TODAY, JournalAnalytics.range(PeriodPreset.WEEK, TODAY, records))
        assertEquals(TODAY.minusDays(10) to TODAY, JournalAnalytics.range(PeriodPreset.ALL, TODAY, records))
        val custom = TODAY.minusDays(3) to TODAY.minusDays(1)
        assertEquals(custom, JournalAnalytics.range(PeriodPreset.CUSTOM, TODAY, records, custom))
    }

    @Test
    fun filterBySourceCauseAndSort() {
        val q = JournalQuery(from = TODAY.minusDays(6), to = TODAY, sources = setOf(PowerSource.GENSET, PowerSource.UPS), sort = JournalSort.DURATION, descending = false)
        assertEquals(listOf(2, 1), JournalAnalytics.filter(records, q).map { it.id })
        assertTrue(JournalAnalytics.filter(records, JournalQuery(causes = setOf(OutageCause.TEST))).isEmpty())
    }

    @Test
    fun statsSumHoursEnergyAndFuel() {
        val s = JournalAnalytics.stats(records)
        assertEquals(3, s.count)
        assertEquals(5.5, s.hours, 1e-9)
        assertEquals(180 * 2 + 45 * 0.5 + 150 * 3.0, s.energyKwh, 1e-9)
        assertEquals(98.4, s.fuelL, 1e-9)
        assertEquals(110.0, s.averageMin, 1e-9)
        assertEquals(3, s.longest?.id)
        assertEquals(1, s.problems)
        assertEquals(0.0, JournalAnalytics.stats(emptyList()).averageMin, 0.0)
    }

    @Test
    fun outageAcrossMidnightIsSplitBetweenDays() {
        val parts = JournalAnalytics.splitByDay(records[0])
        assertEquals(listOf(TODAY.minusDays(1) to 60, TODAY to 60), parts)
        val buckets = JournalAnalytics.buckets(records, TODAY.minusDays(1), TODAY)
        assertEquals(2, buckets.size)
        assertEquals(1.0, buckets[0].hours[PowerSource.GENSET]!!, 1e-9)
        assertEquals(1.5, buckets[1].totalHours, 1e-9) // 1 год ДГУ після півночі + 0,5 год ДБЖ
        assertEquals(98.4, buckets[0].fuelL, 1e-9) // паливо — за датою початку
    }

    @Test
    fun longPeriodsAreGroupedByWeeksStartingMonday() {
        val buckets = JournalAnalytics.buckets(records, TODAY.minusDays(89), TODAY)
        assertTrue(buckets.size in 13..14)
        assertTrue(buckets.all { it.start.dayOfWeek == java.time.DayOfWeek.MONDAY })
        assertEquals(5.5, buckets.sumOf { it.totalHours }, 1e-9)
    }

    @Test
    fun validFormProducesRecordWithAutoFuel() {
        val (r, errors) = RecordForm("2026-11-26", "9:30", "120", PowerSource.GENSET, load = "180,0").validate(TODAY)
        assertTrue(errors.isEmpty())
        assertEquals(LocalTime.of(9, 30), r!!.start)
        assertEquals(98.4, r.fuelL, 1e-9)
    }

    @Test
    fun invalidFormHighlightsEveryField() {
        val (r, errors) = RecordForm("2026-12-01", "25:00", "0", load = "-3", note = "x".repeat(201)).validate(TODAY)
        assertNull(r)
        assertEquals(FormField.entries.toSet(), errors.keys)
        assertTrue(errors[FormField.DATE]!!.contains("майбутньому"))
    }
}
