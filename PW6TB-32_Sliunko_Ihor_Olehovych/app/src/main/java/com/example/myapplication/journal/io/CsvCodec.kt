package com.example.myapplication.journal.io

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.format.DateTimeParseException

/** Проблема в одному рядку (CSV) або записі (JSON); line — номер рядка файлу або запису, починаючи з 1. */
data class ParseIssue(val line: Int, val message: String)

/** Результат читання файлу: коректні записи, відхилені рядки та загальна кількість рядків даних. */
data class ParseResult(val records: List<OutageRecord>, val issues: List<ParseIssue>, val rows: Int) {
    val rejected: Int get() = rows - records.size
}

/**
 * Власний парсер і генератор CSV за RFC 4180 без сторонніх бібліотек:
 * лапки навколо полів із роздільником, лапками чи переносом рядка, подвоєні лапки всередині поля,
 * BOM для коректного відкриття кирилиці в Excel. Під час читання роздільник («,» або «;» з Excel)
 * визначається за заголовком, а стовпчики шукаються за назвою, тому їх порядок не важливий.
 */
object CsvCodec {
    val HEADER = listOf("id", "date", "start", "duration_min", "source", "cause", "load_kw", "fuel_l", "status", "note")
    private val REQUIRED = HEADER - listOf("fuel_l", "status", "note")
    private const val BOM = '﻿'
    // STRICT: «31.11.2026» — помилка, а не тихе виправлення на 30.11 (режим SMART за замовчуванням)
    private val DOTTED_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)

    fun encode(records: List<OutageRecord>, delimiter: Char = ','): String = buildString {
        append(BOM)
        appendRow(HEADER, delimiter)
        records.forEach { r ->
            appendRow(
                listOf(
                    r.id.toString(), r.date.toString(), r.start.toString(), r.durationMin.toString(),
                    r.source.name, r.cause.name, number(r.loadKw), number(r.fuelL), r.status.name, r.note,
                ),
                delimiter,
            )
        }
    }

    fun decode(text: String): ParseResult {
        val clean = text.removePrefix(BOM.toString())
        if (clean.isBlank()) return ParseResult(emptyList(), listOf(ParseIssue(1, "файл порожній")), 0)
        val firstLine = clean.lineSequence().first()
        val delimiter = if (firstLine.count { it == ';' } > firstLine.count { it == ',' }) ';' else ','
        val rows = try {
            tokenize(clean, delimiter)
        } catch (e: IllegalArgumentException) {
            return ParseResult(emptyList(), listOf(ParseIssue(1, e.message ?: "некоректний CSV")), 0)
        }
        val header = rows.first().fields.map { it.trim().lowercase() }
        val missing = REQUIRED.filter { it !in header }
        if (missing.isNotEmpty()) {
            return ParseResult(emptyList(), listOf(ParseIssue(1, "немає стовпчиків: ${missing.joinToString()}")), rows.size - 1)
        }
        val index = header.withIndex().associate { it.value to it.index }
        val records = mutableListOf<OutageRecord>()
        val issues = mutableListOf<ParseIssue>()
        val data = rows.drop(1).filterNot { row -> row.fields.all { it.isBlank() } }
        data.forEach { row ->
            if (row.fields.size != header.size) {
                issues += ParseIssue(row.line, "${row.fields.size} полів замість ${header.size}")
                return@forEach
            }
            try {
                val record = parseRecord({ name -> index[name]?.let { row.fields[it].trim() } }, decimalComma = delimiter == ';')
                val problems = record.problems()
                if (problems.isEmpty()) records += record else issues += ParseIssue(row.line, problems.joinToString("; "))
            } catch (e: FieldException) {
                issues += ParseIssue(row.line, e.message!!)
            }
        }
        return ParseResult(records, issues, data.size)
    }

    /** Рядок CSV після розбору лапок; [line] — номер рядка файлу, з якого він починається. */
    data class CsvRow(val line: Int, val fields: List<String>)

    /** Скінченний автомат: поле в лапках може містити роздільник, подвоєні лапки та переноси рядків. */
    fun tokenize(text: String, delimiter: Char = ','): List<CsvRow> {
        val rows = mutableListOf<CsvRow>()
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var line = 1
        var rowStart = 1
        var i = 0
        fun endField() { fields += field.toString(); field.clear() }
        fun endRow() {
            endField()
            rows += CsvRow(rowStart, fields.toList())
            fields.clear()
            rowStart = line
        }
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                inQuotes && c == '"' -> inQuotes = false
                inQuotes -> { if (c == '\n') line++; field.append(c) }
                c == '"' && field.isEmpty() -> inQuotes = true
                c == delimiter -> endField()
                c == '\r' -> Unit // CRLF: рядок завершує наступний '\n'
                c == '\n' -> { line++; endRow() }
                else -> field.append(c)
            }
            i++
        }
        require(!inQuotes) { "незакриті лапки в рядку $rowStart" }
        if (field.isNotEmpty() || fields.isNotEmpty()) endRow()
        return rows
    }

    private class FieldException(message: String) : Exception(message)

    private fun parseRecord(get: (String) -> String?, decimalComma: Boolean): OutageRecord {
        fun text(name: String) = get(name).orEmpty()
        fun int(name: String) = text(name).toIntOrNull() ?: throw FieldException("$name: «${text(name)}» не є цілим числом")
        fun double(name: String, default: Double? = null): Double {
            val raw = text(name).let { if (decimalComma) it.replace(',', '.') else it }
            if (raw.isEmpty() && default != null) return default
            return raw.toDoubleOrNull() ?: throw FieldException("$name: «${text(name)}» не є числом")
        }
        val date = text("date").let { raw ->
            try {
                if ('.' in raw) LocalDate.parse(raw, DOTTED_DATE) else LocalDate.parse(raw)
            } catch (e: DateTimeParseException) {
                throw FieldException("date: «$raw» не є датою (очікується 2026-11-27)")
            }
        }
        val start = text("start").let { raw ->
            try { LocalTime.parse(raw) } catch (e: DateTimeParseException) { throw FieldException("start: «$raw» не є часом (очікується 18:30)") }
        }
        return OutageRecord(
            id = int("id"),
            date = date,
            start = start,
            durationMin = int("duration_min"),
            source = enumValue<PowerSource>(text("source"), "source") { it.label },
            cause = enumValue<OutageCause>(text("cause"), "cause") { it.label },
            loadKw = double("load_kw"),
            fuelL = double("fuel_l", default = 0.0),
            status = if (text("status").isEmpty()) OutageStatus.OK else enumValue<OutageStatus>(text("status"), "status") { it.label },
            note = text("note"),
        )
    }

    /** Значення переліку приймається як код (GENSET) або як підпис українською (ДГУ). */
    private inline fun <reified E : Enum<E>> enumValue(raw: String, name: String, label: (E) -> String): E =
        enumValues<E>().firstOrNull { it.name.equals(raw, ignoreCase = true) || label(it).equals(raw, ignoreCase = true) }
            ?: throw FieldException("$name: невідоме значення «$raw»")

    private fun StringBuilder.appendRow(values: List<String>, delimiter: Char) {
        values.joinTo(this, delimiter.toString()) { escape(it, delimiter) }
        append("\r\n")
    }

    fun escape(value: String, delimiter: Char = ','): String =
        if (value.any { it == delimiter || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    /** Числа без локалі (крапка) і без зайвого «.0» для цілих значень. */
    fun number(value: Double): String =
        if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()
}
