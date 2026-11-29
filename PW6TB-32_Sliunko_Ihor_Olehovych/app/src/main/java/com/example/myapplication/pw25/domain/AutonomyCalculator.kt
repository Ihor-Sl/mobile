package com.example.myapplication.pw25.domain

import com.example.myapplication.journal.OutageGenerator
import java.time.LocalTime

/** Поля форми калькулятора (для підсвічування помилок). */
enum class AutonomyField { LOAD, BATTERY, SOC, DOD, EFFICIENCY, FUEL, TARGET }

/** Значення форми у вигляді рядків, як їх ввів користувач. */
data class AutonomyForm(
    val load: String = "180",
    val battery: String = "40",
    val soc: String = "100",
    val dod: String = "80",
    val efficiency: String = "94",
    val fuel: String = "1000",
    val target: String = "24",
)

data class AutonomyInput(
    val loadKw: Double,
    val batteryKwh: Double,
    val socPercent: Double,
    val dodPercent: Double,
    val efficiencyPercent: Double,
    val fuelL: Double,
    val targetHours: Double,
)

data class AutonomyResult(
    /** Енергія АКБ, яку можна відібрати до мінімального допустимого заряду, кВт·год. */
    val batteryUsableKwh: Double,
    val batteryHours: Double,
    val fuelPerHour: Double,
    val gensetHours: Double,
    val totalHours: Double,
    val meetsTarget: Boolean,
    /** Скільки палива потрібно додати до цільової автономності (0 — достатньо). */
    val fuelShortageL: Double,
)

/** Одне відключення з прогнозу (графіка) на добу. */
data class OutageSlot(val start: LocalTime, val durationMin: Int)

data class CoverageReport(
    val slots: List<OutageSlot>,
    val totalHours: Double,
    val longestHours: Double,
    val fuelNeededL: Double,
    val enoughFuel: Boolean,
    val longestCovered: Boolean,
)

/**
 * Розрахунок автономності резервного живлення об'єкта:
 * АКБ — розряд від поточного заряду до мінімального (100 − DoD) з урахуванням ККД інвертора,
 * ДГУ — запас палива / погодинна витрата (питома витрата залежить від навантаження, як у журналі ПЗ 22).
 * Чиста функція без Android — основний об'єкт модульних тестів ПЗ 25.
 */
object AutonomyCalculator {
    const val MAX_LOAD_KW = 2000.0

    fun parse(form: AutonomyForm): Pair<AutonomyInput?, Map<AutonomyField, String>> {
        val errors = mutableMapOf<AutonomyField, String>()
        fun number(raw: String, field: AutonomyField, range: ClosedFloatingPointRange<Double>, hint: String): Double? {
            val v = raw.trim().replace(',', '.').replace(" ", "").toDoubleOrNull()
            return when {
                v == null || !v.isFinite() -> { errors[field] = "Введіть число"; null }
                v !in range -> { errors[field] = hint; null }
                else -> v
            }
        }
        val load = number(form.load, AutonomyField.LOAD, 0.1..MAX_LOAD_KW, "Від 0,1 до ${MAX_LOAD_KW.toInt()} кВт")
        val battery = number(form.battery, AutonomyField.BATTERY, 0.0..10_000.0, "Від 0 до 10 000 кВт·год")
        val soc = number(form.soc, AutonomyField.SOC, 0.0..100.0, "Від 0 до 100 %")
        val dod = number(form.dod, AutonomyField.DOD, 0.0..100.0, "Від 0 до 100 %")
        val eff = number(form.efficiency, AutonomyField.EFFICIENCY, 50.0..100.0, "Від 50 до 100 %")
        val fuel = number(form.fuel, AutonomyField.FUEL, 0.0..100_000.0, "Від 0 до 100 000 л")
        val target = number(form.target, AutonomyField.TARGET, 0.5..720.0, "Від 0,5 до 720 год")
        if (errors.isNotEmpty()) return null to errors
        return AutonomyInput(load!!, battery!!, soc!!, dod!!, eff!!, fuel!!, target!!) to emptyMap()
    }

    fun calculate(i: AutonomyInput): AutonomyResult {
        val minSoc = 100 - i.dodPercent
        val usable = i.batteryKwh * ((i.socPercent - minSoc).coerceAtLeast(0.0) / 100)
        val batteryHours = usable * i.efficiencyPercent / 100 / i.loadKw
        val fuelPerHour = i.loadKw * OutageGenerator.specificFuel(i.loadKw)
        val gensetHours = i.fuelL / fuelPerHour
        val total = batteryHours + gensetHours
        val shortage = ((i.targetHours - batteryHours).coerceAtLeast(0.0) * fuelPerHour - i.fuelL).coerceAtLeast(0.0)
        return AutonomyResult(usable, batteryHours, fuelPerHour, gensetHours, total, total >= i.targetHours, shortage)
    }

    /** Чи вистачить резерву на прогнозовані відключення: паливо на всі години та автономність на найдовше. */
    fun coverage(result: AutonomyResult, slots: List<OutageSlot>): CoverageReport {
        val total = slots.sumOf { it.durationMin } / 60.0
        val longest = (slots.maxOfOrNull { it.durationMin } ?: 0) / 60.0
        val fuelNeeded = (total * result.fuelPerHour * 10).let { kotlin.math.ceil(it) / 10 }
        return CoverageReport(
            slots = slots.sortedBy { it.start },
            totalHours = total,
            longestHours = longest,
            fuelNeededL = fuelNeeded,
            enoughFuel = fuelNeeded <= result.gensetHours * result.fuelPerHour + 1e-9,
            longestCovered = longest <= result.totalHours,
        )
    }

    /** Тривалість у вигляді «12 год 05 хв»; нескінченність і від'ємні значення не очікуються після перевірки. */
    fun formatHours(hours: Double): String {
        val totalMin = Math.round(hours * 60)
        return "${totalMin / 60} год ${"%02d".format(totalMin % 60)} хв"
    }
}
