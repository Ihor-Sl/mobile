package ua.kpi.tv32.reservecontrol.domain.calc

import kotlin.math.min

/** Модель витрати палива: 30 % номінальної витрати на холостому ході плюс частина, пропорційна навантаженню. */
object FuelModel {
    const val IDLE_SHARE = 0.3

    fun consumptionLph(fullLoadLph: Double, loadKw: Double, ratedKw: Double): Double =
        if (ratedKw <= 0) 0.0 else fullLoadLph * (IDLE_SHARE + (1 - IDLE_SHARE) * (loadKw / ratedKw).coerceIn(0.0, 1.0))
}

/** Модель батареї: незнижуваний залишок заряду та вплив температури на доступну ємність. */
object BatteryModel {
    /** Мінімальний залишок заряду, що захищає АКБ від глибокого розряду, %. */
    const val RESERVE_PERCENT = 20.0
    const val NOMINAL_TEMPERATURE = 25.0
    private const val LOSS_PER_DEGREE = 0.008
    private const val MIN_FACTOR = 0.6

    /** Нижче 25 °C ємність зменшується на 0,8 % на градус, але не більше ніж на 40 %. */
    fun temperatureFactor(temperatureC: Double): Double =
        (1 - LOSS_PER_DEGREE * (NOMINAL_TEMPERATURE - temperatureC).coerceAtLeast(0.0)).coerceAtLeast(MIN_FACTOR)

    /** Енергія, яку батарея віддасть споживачам до незнижуваного залишку, кВт·год. */
    fun usableKwh(capacityKwh: Double, socPercent: Double, efficiencyPercent: Double, temperatureC: Double = NOMINAL_TEMPERATURE): Double =
        capacityKwh * (socPercent - RESERVE_PERCENT).coerceAtLeast(0.0) / 100 * efficiencyPercent / 100 * temperatureFactor(temperatureC)
}

data class AutonomyInput(
    val loadKw: Double,
    val batteryKwh: Double,
    val socPercent: Double,
    val efficiencyPercent: Double,
    val gensetKw: Double,
    val fuelL: Double,
    val fullLoadLph: Double,
    val temperatureC: Double = BatteryModel.NOMINAL_TEMPERATURE,
    val targetHours: Double = 24.0,
)

/** Точка профілю автономної роботи. */
data class ProfilePoint(val timeHours: Double, val batteryPercent: Double, val fuelPercent: Double)

data class AutonomyResult(
    val usableKwh: Double,
    val temperatureFactor: Double,
    /** Фаза, коли працює ДГУ (за потреби разом з АКБ), год. */
    val gensetHours: Double,
    /** Фаза живлення лише від АКБ, год. */
    val batteryHours: Double,
    val gensetLoadPercent: Double,
    val overloaded: Boolean,
    val fuelRateLph: Double,
    val targetHours: Double,
    /** Скільки палива бракує до цільової автономності (null — паливом нестачу не покрити). */
    val fuelShortageL: Double?,
    val profile: List<ProfilePoint>,
) {
    val totalHours: Double get() = gensetHours + batteryHours
    val meetsTarget: Boolean get() = totalHours >= targetHours
}

/**
 * Розрахунок часу автономної роботи:
 *  1) ДГУ, поки є паливо, несе навантаження до номінальної потужності; різницю покриває АКБ;
 *  2) після вичерпання палива все навантаження живить АКБ до незнижуваного залишку.
 */
object AutonomyCalculator {
    private const val PROFILE_STEPS = 24
    private const val EPS = 1e-9

    fun calculate(i: AutonomyInput): AutonomyResult {
        require(i.loadKw > 0) { "навантаження має бути додатним" }
        val usable = BatteryModel.usableKwh(i.batteryKwh, i.socPercent, i.efficiencyPercent, i.temperatureC)
        val hasGenset = i.gensetKw > 0 && i.fuelL > 0 && i.fullLoadLph > 0
        val supply = if (hasGenset) min(i.loadKw, i.gensetKw) else 0.0
        val deficit = i.loadKw - supply
        val fuelRate = if (hasGenset) FuelModel.consumptionLph(i.fullLoadLph, supply, i.gensetKw) else 0.0
        val fuelHours = if (hasGenset) i.fuelL / fuelRate else 0.0

        val gensetPhase = when {
            !hasGenset -> 0.0
            deficit < EPS -> fuelHours
            else -> min(usable / deficit, fuelHours)
        }
        val batteryPhase = (usable - deficit * gensetPhase).coerceAtLeast(0.0) / i.loadKw
        val total = gensetPhase + batteryPhase

        val shortage = when {
            total >= i.targetHours -> 0.0
            // Паливо допоможе лише тоді, коли ДГУ самостійно несе навантаження
            i.gensetKw >= i.loadKw && i.fullLoadLph > 0 -> {
                val rate = FuelModel.consumptionLph(i.fullLoadLph, i.loadKw, i.gensetKw)
                (i.targetHours - total) * rate
            }
            else -> null
        }
        return AutonomyResult(
            usableKwh = usable,
            temperatureFactor = BatteryModel.temperatureFactor(i.temperatureC),
            gensetHours = gensetPhase,
            batteryHours = batteryPhase,
            gensetLoadPercent = if (i.gensetKw > 0) i.loadKw / i.gensetKw * 100 else 0.0,
            overloaded = hasGenset && i.loadKw > i.gensetKw,
            fuelRateLph = fuelRate,
            targetHours = i.targetHours,
            fuelShortageL = shortage,
            profile = profile(i, usable, deficit, gensetPhase, fuelRate, total),
        )
    }

    /** Кусково-лінійний профіль заряду АКБ і рівня палива з точкою зламу в кінці роботи ДГУ. */
    private fun profile(
        i: AutonomyInput,
        usable: Double,
        deficit: Double,
        gensetPhase: Double,
        fuelRate: Double,
        total: Double,
    ): List<ProfilePoint> {
        if (total <= EPS) return listOf(ProfilePoint(0.0, i.socPercent, 100.0))
        val times = (0..PROFILE_STEPS).map { total * it / PROFILE_STEPS }.toMutableList()
        if (gensetPhase > EPS && gensetPhase < total) times += gensetPhase
        times.sort()
        val capacity = i.batteryKwh * BatteryModel.temperatureFactor(i.temperatureC) * i.efficiencyPercent / 100
        return times.map { t ->
            val onGenset = min(t, gensetPhase)
            val onBattery = (t - gensetPhase).coerceAtLeast(0.0)
            val delivered = (deficit * onGenset + i.loadKw * onBattery).coerceAtMost(usable)
            val drop = if (capacity > 0) delivered / capacity * 100 else 0.0
            val fuelLeft = if (i.fuelL > 0) (1 - fuelRate * onGenset / i.fuelL).coerceIn(0.0, 1.0) * 100 else 0.0
            ProfilePoint(t, (i.socPercent - drop).coerceAtLeast(0.0), fuelLeft)
        }
    }
}
