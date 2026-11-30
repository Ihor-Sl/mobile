package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import ua.kpi.tv32.reservecontrol.domain.validation.AuthField
import ua.kpi.tv32.reservecontrol.domain.validation.AuthForm
import ua.kpi.tv32.reservecontrol.domain.validation.AuthValidator
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyField
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyFormParser
import ua.kpi.tv32.reservecontrol.domain.validation.EventField
import ua.kpi.tv32.reservecontrol.domain.validation.EventForm
import ua.kpi.tv32.reservecontrol.domain.validation.EventValidator
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityField
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityForm
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityValidator
import ua.kpi.tv32.reservecontrol.domain.validation.FormResult
import ua.kpi.tv32.reservecontrol.domain.validation.UnitField
import ua.kpi.tv32.reservecontrol.domain.validation.UnitForm
import ua.kpi.tv32.reservecontrol.domain.validation.UnitValidator
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class ValidatorsTest {
    private val now = Fixtures.NOW

    @Suppress("UNCHECKED_CAST")
    private fun <T, F> errors(r: FormResult<T, F>): Map<F, String> = (r as? FormResult.Invalid<F>)?.errors.orEmpty()

    private val goodAuth = AuthForm("operator_1", "Олена Коваль", "olena@reserve.example", "Reserve2026", "Reserve2026")

    @Test
    fun `registration accepts correct data`() {
        assertTrue(AuthValidator.register(goodAuth).isEmpty())
    }

    @Test
    fun `registration reports every wrong field`() {
        val errors = AuthValidator.register(AuthForm("1x", "Олена", "пошта", "короткий", "інший"))
        assertEquals(AuthField.entries.toSet(), errors.keys)
    }

    @Test
    fun `password needs letter and digit`() {
        fun problem(p: String) = AuthValidator.register(goodAuth.copy(password = p, confirm = p))[AuthField.PASSWORD]
        assertEquals("Додайте цифру", problem("abcdefgh"))
        assertEquals("Додайте літеру", problem("12345678"))
        assertEquals("Щонайменше 8 символів", problem("a1"))
    }

    @Test
    fun `password strength grows with variety`() {
        assertEquals(0, AuthValidator.strength("abc"))
        assertEquals(2, AuthValidator.strength("abcdefg1"))
        assertEquals(4, AuthValidator.strength("Abcdef1!"))
    }

    @Test
    fun `login requires both fields`() {
        assertEquals(setOf(AuthField.USERNAME, AuthField.PASSWORD), AuthValidator.login(AuthForm()).keys)
        assertTrue(AuthValidator.login(goodAuth).isEmpty())
    }

    private val goodSite = FacilityForm(name = "Лікарня", address = "вул. Нова, 1", latitude = "50,45", longitude = "30.52", total = "100", critical = "60", queue = "3.2")

    @Test
    fun `facility form converts comma numbers`() {
        val result = FacilityValidator.validate(goodSite, "F-20", now) as FormResult.Valid
        assertEquals(50.45, result.value.location.latitude, 1e-9)
        assertEquals("F-20", result.value.id)
        assertEquals(goodSite.copy(latitude = "50.4500", longitude = "30.5200"), FacilityForm.of(result.value))
    }

    @Test
    fun `facility form checks ranges and relation of loads`() {
        val bad = FacilityForm(name = "Л", address = "", latitude = "95", longitude = "abc", total = "50", critical = "80", queue = "7.3")
        val errors = errors(FacilityValidator.validate(bad, "F-20", now))
        assertEquals(FacilityField.entries.toSet() - FacilityField.TOTAL, errors.keys)
        assertEquals("Не більше повного навантаження", errors[FacilityField.CRITICAL])
        assertEquals("Некоректне число", errors[FacilityField.LONGITUDE])
    }

    @Test
    fun `genset form checks inventory prefix and tank`() {
        val good = UnitForm(UnitKind.GENSET, "dgu-0042", "100", "500", "300", "25", serviced = "01.11.2026")
        val unit = (UnitValidator.validate(good, 0, "F-01", now) as FormResult.Valid).value
        assertEquals("DGU-0042", unit.inventory)
        assertEquals(Fixtures.at(2026, 11, 1), unit.servicedAt)
        val errors = errors(UnitValidator.validate(good.copy(inventory = "UPS-0042", fuel = "900", email = "x@", serviced = TimeText.date(now + 2 * DAY_MS)), 0, "F-01", now))
        assertEquals(setOf(UnitField.INVENTORY, UnitField.FUEL, UnitField.EMAIL, UnitField.SERVICED), errors.keys)
    }

    @Test
    fun `ups form ignores fuel fields`() {
        val form = UnitForm(UnitKind.UPS, "UPS-0001", "50", battery = "80", soc = "95", efficiency = "93")
        assertTrue(UnitValidator.validate(form, 0, "F-01", now) is FormResult.Valid)
        assertEquals(setOf(UnitField.SOC, UnitField.EFFICIENCY), errors(UnitValidator.validate(form.copy(soc = "120", efficiency = "20"), 0, "F-01", now)).keys)
    }

    @Test
    fun `event form checks time and drops fuel for battery`() {
        val form = EventForm("F-01", "30.11.2026 10:00", "45", SupplySource.UPS, load = "40", fuel = "99")
        val event = (EventValidator.validate(form, null, now) as FormResult.Valid).value
        assertEquals(0.0, event.fuelL, 1e-9)
        assertEquals(45, event.durationMin)
        assertEquals(setOf(EventField.START), errors(EventValidator.validate(form.copy(start = "01.12.2026 10:00"), null, now)).keys)
        assertEquals(setOf(EventField.START, EventField.DURATION, EventField.LOAD, EventField.FACILITY), errors(EventValidator.validate(form.copy(facilityId = "", start = "учора", duration = "0", load = ""), null, now)).keys)
    }

    @Test
    fun `editing keeps identifiers of the original event`() {
        val base = Fixtures.event(id = 77, remoteId = "SCADA-1", startedAt = now - DAY_MS)
        val event = (EventValidator.validate(EventForm.of(base), base, now) as FormResult.Valid).value
        assertEquals(77L, event.id)
        assertEquals("SCADA-1", event.remoteId)
    }

    @Test
    fun `autonomy form needs every number in range`() {
        val good = AutonomyField.entries.associateWith { "50" }
        assertTrue(AutonomyFormParser.parse(good) is FormResult.Valid)
        assertEquals("Від 50 до 100 %", errors(AutonomyFormParser.parse(good + (AutonomyField.EFFICIENCY to "10")))[AutonomyField.EFFICIENCY])
        assertEquals("Введіть значення", errors(AutonomyFormParser.parse(good - AutonomyField.LOAD))[AutonomyField.LOAD])
    }
}
