package ua.kpi.tv32.reservecontrol.domain.model

import ua.kpi.tv32.reservecontrol.domain.calc.BusMetrics
import ua.kpi.tv32.reservecontrol.domain.calc.PhaseMath
import ua.kpi.tv32.reservecontrol.domain.calc.Phasor
import ua.kpi.tv32.reservecontrol.domain.calc.ThreePhase

/** Джерело, від якого живиться навантаження. */
enum class SupplySource(val label: String) {
    GRID("Мережа"),
    UPS("ДБЖ / АКБ"),
    GENSET("ДГУ"),
    NONE("Знеструмлено"),
}

/** Етап роботи автоматичного вводу резерву (АВР). */
enum class AtsStage(val label: String, val description: String, val source: SupplySource) {
    GRID("Живлення від мережі", "Основний ввід під напругою, ДГУ в режимі очікування", SupplySource.GRID),
    OUTAGE("Зникла напруга мережі", "ДБЖ живить критичне навантаження, подано команду пуску ДГУ", SupplySource.UPS),
    GENSET_START("Пуск ДГУ", "Розгін дизель-генератора до 50 Гц і збудження до 230 В", SupplySource.UPS),
    GENSET("Живлення від ДГУ", "АВР перемкнув навантаження на дизель-генератор", SupplySource.GENSET),
    RETURN_WAIT("Мережа відновлена", "Контроль стабільності мережі перед зворотним перемиканням", SupplySource.GENSET),
    START_FAILED("ДГУ недоступний", "Резерв тримається лише на АКБ, потрібен виїзд бригади", SupplySource.UPS),
    BLACKOUT("Знеструмлено", "Мережі немає, ДГУ не працює, АКБ розряджені до резерву", SupplySource.NONE),
}

data class StageEvent(val timeMs: Long, val stage: AtsStage)

/** Параметри об'єкта, потрібні моделі шини АВР. */
data class SiteConfig(
    val facilityId: String,
    val name: String,
    val totalLoadKw: Double,
    val criticalLoadKw: Double,
    val gensetKw: Double,
    val fullLoadLph: Double,
    val tankL: Double,
    val fuelL: Double,
    val batteryKwh: Double,
    val socPercent: Double,
    val efficiency: Double,
    /** ДГУ може запуститися: немає ТО, несправності та є хоч якесь паливо. */
    val gensetAvailable: Boolean,
)

/** Поточний стан об'єкта, який публікує модель телеметрії. */
data class LiveState(
    val facilityId: String,
    val stage: AtsStage = AtsStage.GRID,
    val stageTime: Double = 0.0,
    val timeMs: Long = 0,
    val gridAvailable: Boolean = true,
    val unbalanced: Boolean = false,
    val voltages: ThreePhase = GRID_VOLTAGES,
    val frequency: Double = PhaseMath.NOMINAL_F,
    val loadKw: Double = 0.0,
    val socPercent: Double = 100.0,
    val fuelL: Double = 0.0,
    val batteryTempC: Double = 24.0,
    val gensetFreq: Double = 0.0,
    val gensetVolt: Double = 0.0,
    val startAttempt: Int = 0,
    val outage: OutageProgress? = null,
    val events: List<StageEvent> = emptyList(),
    /** Значення з реєстру, на основі яких модель отримала рівень палива й заряд. */
    val registryFuelL: Double = 0.0,
    val registrySoc: Double = 0.0,
) {
    val powerFactor: Double get() = if (stage.source == SupplySource.UPS) 0.98 else 0.92
    private val phaseShare: Triple<Double, Double, Double>
        get() = if (unbalanced && stage.source != SupplySource.UPS) Triple(1.0, 1.4, 1.0) else Triple(1.0, 1.0, 1.0)
    val currents: ThreePhase get() = PhaseMath.loadCurrents(voltages, loadKw, powerFactor, phaseShare)
    val metrics: BusMetrics get() = PhaseMath.metrics(voltages, currents)
    val averageVoltage: Double get() = (voltages.a.rms + voltages.b.rms + voltages.c.rms) / 3

    companion object {
        val GRID_VOLTAGES = ThreePhase(Phasor(231.0, 0.0), Phasor(229.0, -120.0), Phasor(230.5, 120.0))
    }
}

/** Накопичені показники поточного відключення (модельний час). */
data class OutageProgress(
    val startedAt: Long,
    val test: Boolean,
    val modelMinutes: Double = 0.0,
    val energyKwh: Double = 0.0,
    val fuelL: Double = 0.0,
    val gensetMinutes: Double = 0.0,
    val maxStartAttempt: Int = 0,
    val failed: Boolean = false,
)

/** Запис вимірювань для історії та аналітики енергоспоживання. */
data class TelemetryReading(
    val facilityId: String,
    val timestamp: Long,
    val power: Double,
    val voltage: Double,
    val current: Double,
    val frequency: Double,
    val powerFactor: Double,
    val source: SupplySource,
    val socPercent: Double,
    val fuelL: Double,
)
