package ua.kpi.tv32.reservecontrol.domain.calc

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Комплексне число для векторних (фазорних) обчислень трифазної мережі. */
data class Complex(val re: Double, val im: Double) {
    operator fun plus(o: Complex) = Complex(re + o.re, im + o.im)
    operator fun minus(o: Complex) = Complex(re - o.re, im - o.im)
    operator fun times(o: Complex) = Complex(re * o.re - im * o.im, re * o.im + im * o.re)
    operator fun times(k: Double) = Complex(re * k, im * k)
    operator fun div(k: Double) = Complex(re / k, im / k)
    val abs: Double get() = hypot(re, im)
    val argDeg: Double get() = Math.toDegrees(atan2(im, re))

    companion object {
        fun polar(magnitude: Double, angleDeg: Double): Complex {
            val rad = Math.toRadians(angleDeg)
            return Complex(magnitude * cos(rad), magnitude * sin(rad))
        }
    }
}

/** Фазор: діюче (RMS) значення та початкова фаза у градусах. */
data class Phasor(val rms: Double, val angleDeg: Double) {
    val complex: Complex get() = Complex.polar(rms, angleDeg)
}

enum class Phase(val label: String) { A("A"), B("B"), C("C") }

data class ThreePhase(val a: Phasor, val b: Phasor, val c: Phasor) {
    operator fun get(phase: Phase) = when (phase) {
        Phase.A -> a
        Phase.B -> b
        Phase.C -> c
    }

    fun map(transform: (Phase, Phasor) -> Phasor) = ThreePhase(transform(Phase.A, a), transform(Phase.B, b), transform(Phase.C, c))

    companion object {
        /** Симетрична система з прямою послідовністю фаз: A 0°, B −120°, C +120°. */
        fun balanced(rms: Double, shiftDeg: Double = 0.0) =
            ThreePhase(Phasor(rms, shiftDeg), Phasor(rms, shiftDeg - 120), Phasor(rms, shiftDeg + 120))

        val ZERO = balanced(0.0)
    }
}

/** Рівень якості показника відносно норм ДСТУ EN 50160. */
enum class Quality { GOOD, WARN, BAD }

/** Розрахункові показники шини для поточного знімка. */
data class BusMetrics(
    val lineAB: Double,
    val lineBC: Double,
    val lineCA: Double,
    val positive: Double,
    val negative: Double,
    val unbalancePercent: Double,
    val activeKw: Double,
    val reactiveKvar: Double,
    val powerFactor: Double,
)

object PhaseMath {
    const val NOMINAL_V = 230.0
    const val NOMINAL_F = 50.0

    /** Допуск порівняння: 50,2 − 50 у Double дорівнює 0,2000…03, тому межа без допуску не виконувалась би. */
    private const val EPS = 1e-9

    /** Оператор повороту a = 1∠120°. */
    private val A = Complex.polar(1.0, 120.0)
    private val A2 = A * A

    /**
     * Метод симетричних складових (Фортеск'ю):
     * U0 = (Ua + Ub + Uc) / 3, U1 = (Ua + a·Ub + a²·Uc) / 3, U2 = (Ua + a²·Ub + a·Uc) / 3.
     */
    fun symmetrical(u: ThreePhase): Triple<Complex, Complex, Complex> {
        val a = u.a.complex
        val b = u.b.complex
        val c = u.c.complex
        val zero = (a + b + c) / 3.0
        val positive = (a + A * b + A2 * c) / 3.0
        val negative = (a + A2 * b + A * c) / 3.0
        return Triple(zero, positive, negative)
    }

    /** Коефіцієнт несиметрії за зворотною послідовністю K2U = |U2| / |U1| · 100 %. */
    fun unbalancePercent(u: ThreePhase): Double {
        val (_, positive, negative) = symmetrical(u)
        return if (positive.abs < 1e-9) 0.0 else negative.abs / positive.abs * 100
    }

    /** Лінійна напруга — модуль різниці фазних векторів (для симетричної системи √3 · Uф). */
    fun lineVoltage(u: ThreePhase, from: Phase, to: Phase): Double = (u[from].complex - u[to].complex).abs

    /** Активна та реактивна потужність трьох фаз: Σ U·I·cos φ і Σ U·I·sin φ, кВт і квар. */
    fun power(u: ThreePhase, i: ThreePhase): Pair<Double, Double> {
        var p = 0.0
        var q = 0.0
        Phase.entries.forEach { ph ->
            val phi = Math.toRadians(u[ph].angleDeg - i[ph].angleDeg)
            p += u[ph].rms * i[ph].rms * cos(phi)
            q += u[ph].rms * i[ph].rms * sin(phi)
        }
        return p / 1000 to q / 1000
    }

    fun metrics(u: ThreePhase, i: ThreePhase): BusMetrics {
        val (_, positive, negative) = symmetrical(u)
        val (p, q) = power(u, i)
        val s = hypot(p, q)
        return BusMetrics(
            lineAB = lineVoltage(u, Phase.A, Phase.B),
            lineBC = lineVoltage(u, Phase.B, Phase.C),
            lineCA = lineVoltage(u, Phase.C, Phase.A),
            positive = positive.abs,
            negative = negative.abs,
            unbalancePercent = unbalancePercent(u),
            activeKw = p,
            reactiveKvar = q,
            powerFactor = if (s < 1e-9) 1.0 else p / s,
        )
    }

    /** Миттєве значення: u(t) = √2 · U · sin(2π f t + φ + θ), де θ — додатковий поворот (кадр осцилографа). */
    fun instantaneous(p: Phasor, frequencyHz: Double, timeSec: Double): Double =
        sqrt(2.0) * p.rms * sin(2 * PI * frequencyHz * timeSec + Math.toRadians(p.angleDeg))

    /** Струми навантаження потужністю [kw] з коефіцієнтом потужності [pf] (індуктивний характер — відставання). */
    fun loadCurrents(
        u: ThreePhase,
        kw: Double,
        pf: Double,
        phaseShare: Triple<Double, Double, Double> = Triple(1.0, 1.0, 1.0),
    ): ThreePhase {
        val lag = Math.toDegrees(kotlin.math.acos(pf.coerceIn(0.05, 1.0)))
        val total = phaseShare.first + phaseShare.second + phaseShare.third
        val shares = listOf(phaseShare.first, phaseShare.second, phaseShare.third)
        return u.map { ph, v ->
            val perPhaseW = kw * 1000 * shares[ph.ordinal] / total
            val current = if (v.rms < 1.0) 0.0 else perPhaseW / (v.rms * pf)
            Phasor(current, v.angleDeg - lag)
        }
    }

    /** Відхилення напруги: норма ±5 %, допустимо ±10 % (207…253 В). */
    fun voltageQuality(rms: Double): Quality {
        val deviation = kotlin.math.abs(rms - NOMINAL_V) / NOMINAL_V * 100
        return when {
            deviation <= 5 + EPS -> Quality.GOOD
            deviation <= 10 + EPS -> Quality.WARN
            else -> Quality.BAD
        }
    }

    /** Відхилення частоти: ±0,2 Гц — норма, ±1 % (49,5…50,5 Гц) — допустимо. */
    fun frequencyQuality(f: Double): Quality {
        val deviation = kotlin.math.abs(f - NOMINAL_F)
        return when {
            deviation <= 0.2 + EPS -> Quality.GOOD
            deviation <= 0.5 + EPS -> Quality.WARN
            else -> Quality.BAD
        }
    }

    /** Несиметрія: до 2 % — норма, до 4 % — допустимо. */
    fun unbalanceQuality(k2u: Double): Quality = when {
        k2u <= 2 + EPS -> Quality.GOOD
        k2u <= 4 + EPS -> Quality.WARN
        else -> Quality.BAD
    }
}
