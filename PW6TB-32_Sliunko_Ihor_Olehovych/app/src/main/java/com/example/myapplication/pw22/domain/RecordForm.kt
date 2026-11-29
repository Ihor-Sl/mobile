package com.example.myapplication.pw22.domain

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageGenerator
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

/** Поле форми, до якого належить помилка перевірки. */
enum class FormField { DATE, START, DURATION, LOAD, NOTE }

/**
 * Дані форми «Новий запис» у вигляді рядків, як їх ввів користувач.
 * [validate] перевіряє кожне поле й повертає готовий запис або помилки для підсвічування полів.
 * Витрата палива для ДГУ розраховується автоматично за питомою витратою.
 */
data class RecordForm(
    val date: String = "",
    val start: String = "",
    val duration: String = "",
    val source: PowerSource = PowerSource.GENSET,
    val cause: OutageCause = OutageCause.GRID_FAILURE,
    val load: String = "",
    val status: OutageStatus = OutageStatus.OK,
    val note: String = "",
) {
    fun validate(today: LocalDate): Pair<OutageRecord?, Map<FormField, String>> {
        val errors = mutableMapOf<FormField, String>()
        val parsedDate = try {
            LocalDate.parse(date.trim())
        } catch (e: DateTimeParseException) {
            errors[FormField.DATE] = "Формат дати: 2026-11-27"
            null
        }
        if (parsedDate != null && parsedDate.isAfter(today)) errors[FormField.DATE] = "Дата не може бути в майбутньому"
        val parsedStart = try {
            LocalTime.parse(start.trim().let { if (it.length == 4 && it[1] == ':') "0$it" else it })
        } catch (e: DateTimeParseException) {
            errors[FormField.START] = "Формат часу: 18:30"
            null
        }
        val minutes = duration.trim().toIntOrNull()
        when {
            minutes == null -> errors[FormField.DURATION] = "Ціле число хвилин"
            minutes !in 1..OutageRecord.MAX_DURATION_MIN -> errors[FormField.DURATION] = "Від 1 до ${OutageRecord.MAX_DURATION_MIN} хв"
        }
        // Кома як десятковий роздільник — звична для українських користувачів
        val kw = load.trim().replace(',', '.').toDoubleOrNull()
        when {
            kw == null -> errors[FormField.LOAD] = "Число, наприклад 182,5"
            kw <= 0 || kw > OutageRecord.MAX_LOAD_KW -> errors[FormField.LOAD] = "Від 0 до ${OutageRecord.MAX_LOAD_KW.toInt()} кВт"
        }
        if (note.length > OutageRecord.MAX_NOTE) errors[FormField.NOTE] = "Не довше ${OutageRecord.MAX_NOTE} символів"
        if (errors.isNotEmpty()) return null to errors
        val fuel = if (source == PowerSource.GENSET) OutageGenerator.fuelFor(kw!!, minutes!!) else 0.0
        return OutageRecord(
            id = Int.MAX_VALUE, // справжній ідентифікатор призначає репозиторій
            date = parsedDate!!,
            start = parsedStart!!,
            durationMin = minutes!!,
            source = source,
            cause = cause,
            loadKw = kw!!,
            fuelL = fuel,
            status = status,
            note = note.trim(),
        ) to emptyMap()
    }
}
