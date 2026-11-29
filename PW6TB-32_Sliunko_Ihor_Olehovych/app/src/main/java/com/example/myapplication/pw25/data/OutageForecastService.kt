package com.example.myapplication.pw25.data

import com.example.myapplication.pw25.domain.OutageSlot
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay

/**
 * Джерело прогнозу відключень на добу (графік обленерго). Інтерфейс дозволяє підмінити
 * мережевий виклик тестовими даними (mocked data) у модульних і UI-тестах.
 */
interface OutageForecastService {
    suspend fun forecast(date: LocalDate, queue: String): List<OutageSlot>
}

/**
 * Демонстраційна реалізація: імітує запит до сервера із затримкою [latencyMs]
 * і повертає графік для черги; [offline] імітує відсутність зв'язку.
 */
class DemoForecastService(private val latencyMs: Long = 1_200) : OutageForecastService {
    @Volatile var offline: Boolean = false

    override suspend fun forecast(date: LocalDate, queue: String): List<OutageSlot> {
        delay(latencyMs)
        if (offline) throw IOException("немає з'єднання з сервером прогнозів")
        // Графік повторюється кожні 3 доби залежно від номера черги, як у ПЗ 19
        val shift = (date.toEpochDay() + queue.filter(Char::isDigit).sumOf { it.digitToInt() }) % 3
        return when (shift.toInt()) {
            0 -> listOf(OutageSlot(LocalTime.of(8, 0), 240), OutageSlot(LocalTime.of(18, 0), 180))
            1 -> listOf(OutageSlot(LocalTime.of(12, 0), 240), OutageSlot(LocalTime.of(21, 0), 120))
            else -> listOf(OutageSlot(LocalTime.of(4, 0), 180), OutageSlot(LocalTime.of(14, 0), 240), OutageSlot(LocalTime.of(20, 0), 120))
        }
    }
}
