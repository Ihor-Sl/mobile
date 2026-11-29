package com.example.myapplication.journal

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Детермінований приклад журналу відключень міської лікарні (варіант 18):
 * відключення за графіком, аварії в мережі, щомісячні планові роботи та щотижневий тестовий пуск ДГУ.
 * Однакове [seed] і дата дають однаковий журнал — це потрібно для тестів і звіту.
 */
class OutageGenerator(private val seed: Long = 18) {

    fun generate(today: LocalDate, days: Int = 120): List<OutageRecord> {
        val result = mutableListOf<OutageRecord>()
        for (offset in days - 1 downTo 0) {
            val date = today.minusDays(offset.toLong())
            val rnd = Random(seed * 100_000 + date.toEpochDay())
            val planned = mutableListOf<Planned>()
            if (date.dayOfWeek == DayOfWeek.MONDAY) planned += Planned(LocalTime.of(10, 0), 30, OutageCause.TEST)
            if (date.dayOfMonth == 15) planned += Planned(LocalTime.of(9, 0), 180, OutageCause.MAINTENANCE)
            if (rnd.nextDouble() < SCHEDULE_PROBABILITY) {
                val count = if (rnd.nextDouble() < 0.35) 2 else 1
                SCHEDULE_SLOTS.shuffled(rnd).take(count).forEach { hour ->
                    val duration = SCHEDULE_DURATIONS.random(rnd) + rnd.nextInt(0, 11)
                    planned += Planned(LocalTime.of(hour, rnd.nextInt(0, 4) * 5), duration, OutageCause.SCHEDULE)
                }
            }
            if (rnd.nextDouble() < FAILURE_PROBABILITY) {
                val start = LocalTime.of(rnd.nextInt(0, 24), rnd.nextInt(0, 12) * 5)
                val duration = 3 + (rnd.nextDouble().pow(2) * 92).roundToInt()
                planned += Planned(start, duration, OutageCause.GRID_FAILURE)
            }
            // Перекриття відключень у межах доби відкидаються, лишається те, що почалось раніше
            val accepted = mutableListOf<Planned>()
            planned.sortedBy { it.start }.forEach { p ->
                val overlaps = accepted.any { a -> p.startMin < a.startMin + a.duration && a.startMin < p.startMin + p.duration }
                if (!overlaps) accepted += p
            }
            accepted.forEach { p -> result += p.toRecord(result.size + 1, date, rnd) }
        }
        return result
    }

    private data class Planned(val start: LocalTime, val duration: Int, val cause: OutageCause) {
        val startMin get() = start.hour * 60 + start.minute
    }

    private fun Planned.toRecord(id: Int, date: LocalDate, rnd: Random): OutageRecord {
        val source = when (cause) {
            OutageCause.TEST -> PowerSource.GENSET
            OutageCause.MAINTENANCE -> PowerSource.RESERVE
            OutageCause.SCHEDULE -> PowerSource.GENSET
            OutageCause.GRID_FAILURE -> when {
                duration <= UPS_ONLY_MIN -> PowerSource.UPS
                rnd.nextDouble() < 0.25 -> PowerSource.RESERVE
                else -> PowerSource.GENSET
            }
        }
        val load = when {
            cause == OutageCause.TEST -> 60.0
            source == PowerSource.UPS -> rnd.nextInt(42, 49).toDouble()
            start.hour in 8..19 -> rnd.nextInt(170, 211).toDouble()
            else -> rnd.nextInt(120, 141).toDouble()
        }
        var status = OutageStatus.OK
        var note = ""
        if (source == PowerSource.GENSET && cause != OutageCause.TEST) {
            val roll = rnd.nextDouble()
            if (roll < 0.015) {
                status = OutageStatus.FAILED
                note = "АВР не перемкнув, ручне перемикання \"QF2\""
            } else if (roll < 0.075) {
                status = OutageStatus.DELAYED
                note = "Пуск з 2-ї спроби, низька температура"
            }
        }
        if (note.isEmpty() && cause == OutageCause.SCHEDULE && rnd.nextDouble() < 0.3) note = "Черга 3.1; попередження за 30 хв"
        if (note.isEmpty() && cause == OutageCause.GRID_FAILURE && duration > 30) note = "Пошкодження кабелю 10 кВ"
        val fuel = if (source == PowerSource.GENSET) fuelFor(load, duration) else 0.0
        return OutageRecord(id, date, start, duration, source, cause, load, fuel, status, note)
    }

    companion object {
        private const val SCHEDULE_PROBABILITY = 0.45
        private const val FAILURE_PROBABILITY = 0.12
        private const val UPS_ONLY_MIN = 10
        private val SCHEDULE_SLOTS = listOf(6, 10, 14, 18, 21)
        private val SCHEDULE_DURATIONS = listOf(120, 150, 180, 240)

        /**
         * Питома витрата ДГУ зростає при малому навантаженні: 0,24 + 6 / P л/кВт·год
         * (200 кВт -> 0,27; 60 кВт -> 0,34). Результат округлюється до 0,1 л.
         */
        fun specificFuel(loadKw: Double): Double = 0.24 + 6.0 / max(loadKw, 40.0)

        fun fuelFor(loadKw: Double, durationMin: Int): Double =
            (loadKw * durationMin / 60.0 * specificFuel(loadKw) * 10).roundToInt() / 10.0
    }
}
