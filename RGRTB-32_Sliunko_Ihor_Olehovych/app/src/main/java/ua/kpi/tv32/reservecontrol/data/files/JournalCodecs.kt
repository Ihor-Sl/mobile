package ua.kpi.tv32.reservecontrol.data.files

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import ua.kpi.tv32.reservecontrol.core.text.parseNumber
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import java.util.Locale

/** Проблема в рядку файлу (нумерація з 1). */
data class ParseIssue(val line: Int, val message: String)

/** Результат читання: коректні записи та відхилені рядки. */
data class ParseResult(val events: List<OutageEvent>, val issues: List<ParseIssue>)

enum class ExportFormat(val extension: String, val mime: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json"),
}

/** Читання й запис журналу; обидва формати повертають однакові доменні записи. */
object JournalCodec {
    fun encode(events: List<OutageEvent>, format: ExportFormat): String = when (format) {
        ExportFormat.CSV -> CsvCodec.encode(events)
        ExportFormat.JSON -> JsonCodec.encode(events)
    }

    /** Формат визначається за вмістом, а не за розширенням файлу. */
    fun decode(text: String): ParseResult {
        val content = text.removePrefix(CsvCodec.BOM)
        return if (content.trimStart().startsWith("{") || content.trimStart().startsWith("[")) JsonCodec.decode(content) else CsvCodec.decode(content)
    }
}

/**
 * CSV за RFC 4180: лапки навколо полів із роздільником чи переносом, BOM для кирилиці в Excel.
 * Роздільник «,» або «;» визначається за заголовком, стовпчики шукаються за назвою.
 */
object CsvCodec {
    const val BOM = "\uFEFF"
    private val HEADER = listOf(
        "facility_id",
        "start",
        "duration_min",
        "source",
        "cause",
        "load_kw",
        "fuel_l",
        "status",
        "note",
        "remote_id",
    )
    private val REQUIRED = listOf("facility_id", "start", "duration_min", "source", "cause", "load_kw")

    fun encode(events: List<OutageEvent>): String = buildString {
        append(BOM)
        appendRow(HEADER)
        events.forEach { e ->
            appendRow(
                listOf(
                    e.facilityId, TimeText.iso(e.startedAt), e.durationMin.toString(), e.source.name, e.cause.name,
                    String.format(
                        Locale.ROOT,
                        "%.1f",
                        e.loadKw,
                    ), String.format(Locale.ROOT, "%.1f", e.fuelL), e.status.name, e.note, e.remoteId.orEmpty(),
                )
            )
        }
    }

    private fun StringBuilder.appendRow(cells: List<String>) {
        cells.forEachIndexed { i, cell ->
            if (i > 0) append(',')
            val quoted = cell.any { it == ',' || it == ';' || it == '"' || it == '\n' || it == '\r' }
            if (quoted) append('"').append(cell.replace("\"", "\"\"")).append('"') else append(cell)
        }
        append("\r\n")
    }

    fun decode(text: String): ParseResult {
        val content = text.removePrefix(BOM)
        val firstLine = content.lineSequence().firstOrNull().orEmpty()
        val delimiter = if (firstLine.count { it == ';' } > firstLine.count { it == ',' }) ';' else ','
        val rows = parseRows(content, delimiter).filter { row -> row.cells.any { it.isNotBlank() } }
        if (rows.isEmpty()) return ParseResult(emptyList(), listOf(ParseIssue(1, "Файл порожній")))
        val columns = rows.first().cells.map { it.trim().lowercase() }
        val missing = REQUIRED.filter { it !in columns }
        if (missing.isNotEmpty()) return ParseResult(emptyList(), listOf(ParseIssue(1, "Немає стовпчиків: ${missing.joinToString()}")))
        val issues = mutableListOf<ParseIssue>()
        val events = rows.drop(1).mapNotNull { row ->
            fun cell(name: String) = columns.indexOf(name).let { i -> row.cells.getOrNull(i)?.trim().orEmpty() }
            val draft = RawEvent(
                cell("facility_id"), cell("start"), cell("duration_min").toIntOrNull(), cell("source"), cell("cause"),
                parseNumber(cell("load_kw")), parseNumber(cell("fuel_l")) ?: 0.0, cell("status").ifEmpty { "OK" }, cell("note"), cell("remote_id").ifEmpty { null },
            )
            draft.toEvent { issues += ParseIssue(row.line, it) }
        }
        return ParseResult(events, issues)
    }

    private class Row(val line: Int, val cells: List<String>)

    private fun parseRows(text: String, delimiter: Char): List<Row> {
        val rows = mutableListOf<Row>()
        var cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var line = 1
        var rowLine = 1
        var i = 0
        fun endRow() {
            cells += cell.toString()
            cell.clear()
            rows += Row(rowLine, cells)
            cells = mutableListOf()
        }
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == delimiter -> { cells += cell.toString(); cell.clear() }
                !quoted && ch == '\n' -> { endRow(); line++; rowLine = line }
                !quoted && ch == '\r' -> Unit
                else -> { if (ch == '\n') line++; cell.append(ch) }
            }
            i++
        }
        if (cell.isNotEmpty() || cells.isNotEmpty()) endRow()
        return rows
    }
}

/** JSON-документ із версією формату: наступні версії зможуть читати старі файли. */
object JsonCodec {
    private const val VERSION = 1
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; explicitNulls = false }

    @Serializable
    private data class Document(val version: Int = VERSION, val events: List<EventJson> = emptyList())

    @Serializable
    private data class EventJson(
        @SerialName("facility_id") val facilityId: String = "",
        val start: String = "",
        @SerialName("duration_min") val durationMin: Int? = null,
        val source: String = "",
        val cause: String = "",
        @SerialName("load_kw") val loadKw: Double? = null,
        @SerialName("fuel_l") val fuelL: Double = 0.0,
        val status: String = "OK",
        val note: String = "",
        @SerialName("remote_id") val remoteId: String? = null,
    )

    fun encode(events: List<OutageEvent>): String = json.encodeToString(
        Document.serializer(),
        Document(events = events.map { e ->
            EventJson(
                e.facilityId,
                TimeText.iso(e.startedAt),
                e.durationMin,
                e.source.name,
                e.cause.name,
                e.loadKw,
                e.fuelL,
                e.status.name,
                e.note,
                e.remoteId,
            )
        }),
    )

    fun decode(text: String): ParseResult {
        val document = try {
            json.decodeFromString(Document.serializer(), text)
        } catch (e: SerializationException) {
            return ParseResult(emptyList(), listOf(ParseIssue(1, "Некоректний JSON")))
        }
        if (document.version > VERSION) return ParseResult(
            emptyList(),
            listOf(ParseIssue(1, "Формат версії ${document.version} не підтримується")),
        )
        val issues = mutableListOf<ParseIssue>()
        val events = document.events.mapIndexedNotNull { i, d ->
            RawEvent(d.facilityId, d.start, d.durationMin, d.source, d.cause, d.loadKw, d.fuelL, d.status, d.note, d.remoteId)
                .toEvent { issues += ParseIssue(i + 1, it) }
        }
        return ParseResult(events, issues)
    }
}

/** Сирі поля запису, спільні для CSV і JSON; перевірка значень виконується в одному місці. */
private class RawEvent(
    val facilityId: String,
    val start: String,
    val durationMin: Int?,
    val source: String,
    val cause: String,
    val loadKw: Double?,
    val fuelL: Double,
    val status: String,
    val note: String,
    val remoteId: String?,
) {
    fun toEvent(reject: (String) -> Unit): OutageEvent? {
        fun fail(message: String): OutageEvent? {
            reject(message)
            return null
        }
        if (facilityId.isBlank()) return fail("не вказано об'єкт")
        val startedAt = TimeText.parseIso(start) ?: return fail("некоректний час «$start»")
        val duration = durationMin ?: return fail("некоректна тривалість")
        val src = SupplySource.entries.firstOrNull { it.name == source && it != SupplySource.GRID } ?: return fail("невідоме джерело «$source»")
        val cs = OutageCause.entries.firstOrNull { it.name == cause } ?: return fail("невідома причина «$cause»")
        val st = OutageStatus.entries.firstOrNull { it.name == status } ?: return fail("невідомий стан «$status»")
        val load = loadKw ?: return fail("некоректне навантаження")
        val event = OutageEvent(0, facilityId, startedAt, duration, src, cs, load, fuelL, st, note, remoteId)
        val problems = event.problems()
        return if (problems.isEmpty()) event else fail(problems.joinToString("; "))
    }
}
