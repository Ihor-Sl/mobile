package ua.kpi.tv32.reservecontrol.domain.validation

import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.parseNumber
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind

/** Результат перевірки форми: значення або помилки за полями. */
sealed interface FormResult<out T, F> {
    data class Valid<T, F>(val value: T) : FormResult<T, F>
    data class Invalid<F>(val errors: Map<F, String>) : FormResult<Nothing, F>
}

/** Накопичує помилки полів під час розбору форми. */
private class Checker<F> {
    val errors = linkedMapOf<F, String>()

    fun number(raw: String, field: F, range: ClosedFloatingPointRange<Double>, unit: String = ""): Double {
        val value = parseNumber(raw)
        when {
            raw.isBlank() -> errors[field] = "Введіть значення"
            value == null -> errors[field] = "Некоректне число"
            value !in range -> errors[field] = "Від ${range.start.fmt()} до ${range.endInclusive.fmt()}${if (unit.isEmpty()) "" else " $unit"}"
        }
        return value ?: 0.0
    }

    fun text(raw: String, field: F, min: Int, max: Int): String {
        val value = raw.trim()
        if (value.length < min) errors[field] = "Щонайменше $min символи"
        if (value.length > max) errors[field] = "Не довше $max символів"
        return value
    }

    fun require(condition: Boolean, field: F, message: String) {
        if (!condition && field !in errors) errors[field] = message
    }

    inline fun <T> result(value: () -> T): FormResult<T, F> =
        if (errors.isEmpty()) FormResult.Valid(value()) else FormResult.Invalid(errors)
}

// ---------- Вхід і реєстрація ----------

enum class AuthField { USERNAME, NAME, EMAIL, PASSWORD, CONFIRM }

data class AuthForm(
    val username: String = "",
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val confirm: String = "",
)

object AuthValidator {
    private val USERNAME = Regex("^[a-z][a-z0-9_]{2,19}$")
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")
    const val MIN_PASSWORD = 8

    fun isEmail(text: String) = EMAIL.matches(text.trim())

    fun login(form: AuthForm): Map<AuthField, String> = buildMap {
        if (form.username.isBlank()) put(AuthField.USERNAME, "Введіть логін")
        if (form.password.isEmpty()) put(AuthField.PASSWORD, "Введіть пароль")
    }

    fun register(form: AuthForm): Map<AuthField, String> = buildMap {
        if (!USERNAME.matches(form.username.trim())) put(AuthField.USERNAME, "3–20 символів: латиниця, цифри, «_», починається з літери")
        if (form.name.trim().split(Regex("\\s+")).size < 2) put(AuthField.NAME, "Вкажіть ім'я та прізвище")
        if (!isEmail(form.email)) put(AuthField.EMAIL, "Некоректна адреса")
        passwordProblem(form.password)?.let { put(AuthField.PASSWORD, it) }
        if (form.confirm != form.password) put(AuthField.CONFIRM, "Паролі не збігаються")
    }

    private fun passwordProblem(p: String): String? = when {
        p.length < MIN_PASSWORD -> "Щонайменше $MIN_PASSWORD символів"
        p.none { it.isLetter() } -> "Додайте літеру"
        p.none { it.isDigit() } -> "Додайте цифру"
        else -> null
    }

    /** Надійність пароля 0…4: довжина, регістри, цифри, спеціальні символи. */
    fun strength(p: String): Int = listOf(
        p.length >= MIN_PASSWORD,
        p.any { it.isUpperCase() } && p.any { it.isLowerCase() },
        p.any { it.isDigit() },
        p.any { !it.isLetterOrDigit() } || p.length >= 14,
    ).count { it }
}

// ---------- Об'єкт ----------

enum class FacilityField { NAME, ADDRESS, LATITUDE, LONGITUDE, TOTAL, CRITICAL, QUEUE }

data class FacilityForm(
    val name: String = "",
    val type: FacilityType = FacilityType.HOSPITAL,
    val category: ReliabilityCategory = ReliabilityCategory.FIRST,
    val status: PowerStatus = PowerStatus.GRID,
    val address: String = "",
    val description: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val total: String = "",
    val critical: String = "",
    val queue: String = "1.1",
) {
    companion object {
        fun of(f: Facility) = FacilityForm(
            f.name, f.type, f.category, f.status, f.address, f.description,
            "%.4f".format(java.util.Locale.ROOT, f.location.latitude),
            "%.4f".format(java.util.Locale.ROOT, f.location.longitude),
            f.totalLoadKw.fmt(), f.criticalLoadKw.fmt(), f.queue,
        )
    }
}

object FacilityValidator {
    private val QUEUE = Regex("^[1-6]\\.[12]$")

    fun validate(form: FacilityForm, id: String, now: Long): FormResult<Facility, FacilityField> {
        val c = Checker<FacilityField>()
        val name = c.text(form.name, FacilityField.NAME, 3, 60)
        val address = c.text(form.address, FacilityField.ADDRESS, 3, 80)
        val lat = c.number(form.latitude, FacilityField.LATITUDE, -90.0..90.0)
        val lon = c.number(form.longitude, FacilityField.LONGITUDE, -180.0..180.0)
        val total = c.number(form.total, FacilityField.TOTAL, 1.0..OutageEvent.MAX_LOAD_KW, "кВт")
        val critical = c.number(form.critical, FacilityField.CRITICAL, 0.5..OutageEvent.MAX_LOAD_KW, "кВт")
        c.require(critical <= total, FacilityField.CRITICAL, "Не більше повного навантаження")
        c.require(QUEUE.matches(form.queue.trim()), FacilityField.QUEUE, "Формат: 1.1 … 6.2")
        return c.result {
            Facility(
                id,
                name,
                form.type,
                form.category,
                form.status,
                GeoPoint(lat, lon),
                address,
                form.description.trim(),
                total,
                critical,
                form.queue.trim(),
                now,
            )
        }
    }
}

// ---------- Резервне джерело ----------

enum class UnitField { INVENTORY, RATED, TANK, FUEL, RATE, BATTERY, SOC, EFFICIENCY, EMAIL, SERVICED }

data class UnitForm(
    val kind: UnitKind = UnitKind.GENSET,
    val inventory: String = "",
    val rated: String = "",
    val tank: String = "",
    val fuel: String = "",
    val rate: String = "",
    val battery: String = "",
    val soc: String = "100",
    val efficiency: String = "94",
    val email: String = "",
    val serviced: String = "",
) {
    companion object {
        fun of(u: ReserveUnit) = UnitForm(
            u.kind, u.inventory, u.ratedKw.fmt(), u.tankL.fmt(), u.fuelL.fmt(), u.fullLoadLph.fmt(),
            u.batteryKwh.fmt(), u.socPercent.fmt(), u.efficiencyPercent.fmt(), u.engineerEmail,
            if (u.servicedAt > 0) TimeText.date(u.servicedAt) else "",
        )
    }
}

object UnitValidator {
    private val INVENTORY = Regex("^(DGU|UPS)-\\d{4}$")

    fun validate(form: UnitForm, id: Long, facilityId: String, now: Long): FormResult<ReserveUnit, UnitField> {
        val c = Checker<UnitField>()
        val inventory = form.inventory.trim().uppercase()
        val prefix = if (form.kind == UnitKind.GENSET) "DGU" else "UPS"
        c.require(INVENTORY.matches(inventory) && inventory.startsWith(prefix), UnitField.INVENTORY, "Формат: $prefix-0001")
        val rated = c.number(form.rated, UnitField.RATED, 1.0..2000.0, "кВт")
        var tank = 0.0
        var fuel = 0.0
        var rate = 0.0
        var battery = 0.0
        var soc = 0.0
        var efficiency = 94.0
        if (form.kind == UnitKind.GENSET) {
            tank = c.number(form.tank, UnitField.TANK, 10.0..50_000.0, "л")
            fuel = c.number(form.fuel, UnitField.FUEL, 0.0..50_000.0, "л")
            rate = c.number(form.rate, UnitField.RATE, 0.5..1000.0, "л/год")
            c.require(fuel <= tank, UnitField.FUEL, "Не більше місткості бака")
        } else {
            battery = c.number(form.battery, UnitField.BATTERY, 0.5..10_000.0, "кВт·год")
            soc = c.number(form.soc, UnitField.SOC, 0.0..100.0, "%")
            efficiency = c.number(form.efficiency, UnitField.EFFICIENCY, 50.0..100.0, "%")
        }
        c.require(form.email.isBlank() || AuthValidator.isEmail(form.email), UnitField.EMAIL, "Некоректна адреса")
        val serviced = if (form.serviced.isBlank()) 0L else TimeText.parseDate(form.serviced) ?: -1L
        c.require(serviced >= 0, UnitField.SERVICED, "Формат дати: дд.мм.рррр")
        c.require(serviced <= now, UnitField.SERVICED, "Дата ТО не може бути в майбутньому")
        return c.result {
            ReserveUnit(
                id,
                facilityId,
                form.kind,
                inventory,
                rated,
                tank,
                fuel,
                rate,
                battery,
                soc,
                efficiency,
                form.email.trim(),
                serviced,
            )
        }
    }
}

// ---------- Подія журналу ----------

enum class EventField { FACILITY, START, DURATION, LOAD, FUEL, NOTE }

data class EventForm(
    val facilityId: String = "",
    val start: String = "",
    val duration: String = "",
    val source: SupplySource = SupplySource.GENSET,
    val cause: OutageCause = OutageCause.GRID_FAILURE,
    val load: String = "",
    val fuel: String = "0",
    val status: OutageStatus = OutageStatus.OK,
    val note: String = "",
) {
    companion object {
        fun of(e: OutageEvent) = EventForm(
            e.facilityId, TimeText.dateTime(e.startedAt), e.durationMin.toString(), e.source, e.cause,
            e.loadKw.fmt(), e.fuelL.fmt(), e.status, e.note,
        )
    }
}

object EventValidator {
    fun validate(form: EventForm, base: OutageEvent?, now: Long): FormResult<OutageEvent, EventField> {
        val c = Checker<EventField>()
        c.require(form.facilityId.isNotBlank(), EventField.FACILITY, "Оберіть об'єкт")
        val start = TimeText.parseDateTime(form.start) ?: 0L
        c.require(start > 0, EventField.START, "Формат: дд.мм.рррр гг:хх")
        c.require(start <= now, EventField.START, "Час не може бути в майбутньому")
        val duration = c.number(form.duration, EventField.DURATION, 1.0..OutageEvent.MAX_DURATION_MIN.toDouble(), "хв").toInt()
        val load = c.number(form.load, EventField.LOAD, 0.0..OutageEvent.MAX_LOAD_KW, "кВт")
        val fuel = if (form.source == SupplySource.GENSET) c.number(form.fuel, EventField.FUEL, 0.0..50_000.0, "л") else 0.0
        c.require(form.note.trim().length <= OutageEvent.MAX_NOTE, EventField.NOTE, "Не довше ${OutageEvent.MAX_NOTE} символів")
        return c.result {
            OutageEvent(
                base?.id ?: 0,
                form.facilityId,
                start,
                duration,
                form.source,
                form.cause,
                load,
                fuel,
                form.status,
                form.note.trim(),
                base?.remoteId,
            )
        }
    }
}

// ---------- Калькулятор автономності ----------

enum class AutonomyField(val label: String, val unit: String, val min: Double, val max: Double) {
    LOAD("Навантаження", "кВт", 0.1, 2000.0),
    BATTERY("Ємність АКБ", "кВт·год", 0.0, 10_000.0),
    SOC("Заряд АКБ", "%", 0.0, 100.0),
    EFFICIENCY("ККД інвертора", "%", 50.0, 100.0),
    GENSET("Потужність ДГУ", "кВт", 0.0, 2000.0),
    FUEL("Запас палива", "л", 0.0, 100_000.0),
    RATE("Витрата ДГУ", "л/год", 0.0, 1000.0),
    TEMPERATURE("Температура АКБ", "°C", -30.0, 50.0),
    TARGET("Цільовий час", "год", 0.5, 720.0),
}

object AutonomyFormParser {
    fun parse(raw: Map<AutonomyField, String>): FormResult<Map<AutonomyField, Double>, AutonomyField> {
        val c = Checker<AutonomyField>()
        val values = AutonomyField.entries.associateWith { f -> c.number(raw[f].orEmpty(), f, f.min..f.max, f.unit) }
        return c.result { values }
    }
}
