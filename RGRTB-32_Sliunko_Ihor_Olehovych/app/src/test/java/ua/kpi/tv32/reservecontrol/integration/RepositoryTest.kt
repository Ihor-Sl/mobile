package ua.kpi.tv32.reservecontrol.integration

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.data.prefs.MemoryTokenStorage
import ua.kpi.tv32.reservecontrol.data.remote.AuthInterceptor
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.HourlyDto
import ua.kpi.tv32.reservecontrol.data.remote.Http
import ua.kpi.tv32.reservecontrol.data.remote.WeatherApi
import ua.kpi.tv32.reservecontrol.data.remote.WeatherDto
import ua.kpi.tv32.reservecontrol.data.remote.server.MemoryAccountStore
import ua.kpi.tv32.reservecontrol.data.remote.server.MemorySiteStore
import ua.kpi.tv32.reservecontrol.data.remote.server.MockDispatchServer
import ua.kpi.tv32.reservecontrol.data.repository.AuthRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.JournalRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.PlanningRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.SiteRepositoryImpl
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.testing.FakeJournalDao
import ua.kpi.tv32.reservecontrol.testing.FakePlanningDao
import ua.kpi.tv32.reservecontrol.testing.FakeSiteDao
import ua.kpi.tv32.reservecontrol.testing.Fixtures
import java.net.UnknownHostException

/** Репозиторії разом із Retrofit, серіалізацією, авторизацією та імітаційним сервером. */
class RepositoryTest {
    private var now = Fixtures.NOW
    private val siteStore = MemorySiteStore()
    private val server = MockDispatchServer(MemoryAccountStore(), siteStore, { now }, latencyMs = 0, slowMs = 0)
    private lateinit var auth: AuthRepositoryImpl
    private val tokens = MemoryTokenStorage()
    private val api: DispatchApi = Http.retrofit(Http.DISPATCH_URL, AuthInterceptor { auth.session.value?.token }, server).create(DispatchApi::class.java)
    private val siteDao = FakeSiteDao()
    private val journalDao = FakeJournalDao()
    private val planningDao = FakePlanningDao()
    private val sites = SiteRepositoryImpl(siteDao, api, { now })
    private val journal = JournalRepositoryImpl(journalDao, api)
    private var weather: () -> WeatherDto = { WeatherDto(HourlyDto(listOf(now / 1000, now / 1000 + 3600), listOf(-5.0, null), listOf(3.0, 4.0))) }
    private val planning = PlanningRepositoryImpl(api, object : WeatherApi {
        override suspend fun forecast(latitude: Double, longitude: Double) = weather()
    }, planningDao, { now })

    @Before
    fun setUp() {
        auth = AuthRepositoryImpl(api, tokens) { now }
    }

    private suspend fun errorOf(block: suspend () -> Unit): AppError? = runSafely(block).appError

    // ---------- Автентифікація ----------

    @Test
    fun `login returns role and stores token`() = runTest {
        // Act
        val session = auth.login(" Operator ", "Oper2026")
        // Assert
        assertEquals(Role.OPERATOR, session.role)
        assertEquals(session, auth.session.value)
        assertNotNull(tokens.read())
    }

    @Test
    fun `wrong password is rejected and locks account after three attempts`() = runTest {
        repeat(3) { assertEquals("invalid_credentials", (errorOf { auth.login("admin", "wrong") } as AppError.Http).reason) }
        assertEquals(423, (errorOf { auth.login("admin", "Admin2026") } as AppError.Http).code)
        now += 31_000
        assertEquals(Role.ADMIN, auth.login("admin", "Admin2026").role)
    }

    @Test
    fun `registered user becomes viewer and can log in again`() = runTest {
        val created = auth.register("newuser", "Новий Користувач", "n@x.example", "Passw0rd")
        assertEquals(Role.VIEWER, created.role)
        auth.logout()
        assertNull(auth.session.value)
        assertEquals("newuser", auth.login("newuser", "Passw0rd").username)
        assertEquals("username_taken", (errorOf { auth.register("newuser", "Інший Хтось", "o@x.example", "Passw0rd") } as AppError.Http).reason)
    }

    @Test
    fun `session is restored until token expires`() = runTest {
        auth.login("viewer", "View2026")
        val second = AuthRepositoryImpl(api, tokens) { now }
        assertEquals("viewer", second.restore()!!.username)
        now += 13 * HOUR_MS
        val third = AuthRepositoryImpl(api, tokens) { now }
        assertNull(third.restore())
        assertNull(tokens.read())
    }

    @Test
    fun `viewer has no access to admin resources`() = runTest {
        auth.login("viewer", "View2026")
        assertEquals(403, (errorOf { auth.audit() } as AppError.Http).code)
        assertNotNull("403 не завершує сесію", auth.session.value)
    }

    @Test
    fun `admin changes roles and reads audit`() = runTest {
        auth.login("admin", "Admin2026")
        auth.setRole("viewer", Role.OPERATOR)
        assertEquals(Role.OPERATOR, auth.users().first { it.username == "viewer" }.role)
        assertTrue(auth.audit().any { it.action == "Зміна ролі viewer" && it.success })
        assertEquals(409, (errorOf { auth.setRole("admin", Role.VIEWER) } as AppError.Http).code)
    }

    @Test
    fun `expired session logs user out`() = runTest {
        auth.login("admin", "Admin2026")
        server.fault = FaultScenario.EXPIRED_401
        assertEquals(401, (errorOf { auth.users() } as AppError.Http).code)
        assertNull(auth.session.value)
    }

    // ---------- Реєстр об'єктів ----------

    @Test
    fun `sync downloads server registry`() = runTest {
        auth.login("operator", "Oper2026")
        val report = sites.sync()
        assertEquals(13, report.added)
        assertEquals(13, sites.sites.first().size)
        val again = sites.sync()
        assertEquals(listOf(0, 0, 0), listOf(again.pushed, again.added, again.updated))
    }

    @Test
    fun `local change is pushed and survives next sync`() = runTest {
        // Arrange
        auth.login("operator", "Oper2026")
        sites.sync()
        val site = sites.find("F-05")!!
        // Act
        val confirmed = sites.saveUnit(site.genset!!.copy(fuelL = 10.0))
        sites.sync()
        // Assert
        assertTrue(confirmed)
        assertFalse(sites.find("F-05")!!.facility.pendingSync)
        assertEquals(10.0, sites.find("F-05")!!.genset!!.fuelL, 1e-9)
        assertTrue("сервер зберіг зміну", siteStore.load()!!.first { it.id == "F-05" }.units!!.any { it.fuelL == 10.0 })
    }

    @Test
    fun `offline change waits for connection`() = runTest {
        auth.login("operator", "Oper2026")
        sites.sync()
        server.fault = FaultScenario.OFFLINE
        assertFalse(sites.save(sites.find("F-01")!!.facility.copy(name = "Нова назва")))
        assertTrue(sites.find("F-01")!!.facility.pendingSync)
        server.fault = FaultScenario.NORMAL
        val report = sites.sync()
        assertEquals(1, report.pushed)
        assertEquals("Нова назва", sites.find("F-01")!!.facility.name)
        assertFalse(sites.find("F-01")!!.facility.pendingSync)
    }

    @Test
    fun `offline deletion is hidden at once and finished later`() = runTest {
        auth.login("operator", "Oper2026")
        sites.sync()
        server.fault = FaultScenario.OFFLINE
        assertFalse(sites.delete("F-02"))
        assertNull(sites.find("F-02"))
        server.fault = FaultScenario.NORMAL
        sites.sync()
        assertFalse(siteDao.facilities.value.containsKey("F-02"))
        assertEquals(12, sites.sites.first().size)
    }

    @Test
    fun `viewer cannot delete and record stays`() = runTest {
        auth.login("viewer", "View2026")
        sites.sync()
        assertEquals(403, (errorOf { sites.delete("F-02") } as AppError.Http).code)
        assertNotNull(sites.find("F-02"))
    }

    @Test
    fun `temporary server error is retried during sync`() = runTest {
        auth.login("operator", "Oper2026")
        server.fault = FaultScenario.TRANSIENT_503
        val attempts = mutableListOf<Int>()
        val report = sites.sync { attempts += it.attempt }
        assertEquals(13, report.added)
        assertEquals(listOf(1, 2), attempts)
    }

    @Test
    fun `permanent server error keeps local data`() = runTest {
        auth.login("operator", "Oper2026")
        sites.sync()
        server.fault = FaultScenario.SERVER_500
        assertEquals(500, (errorOf { sites.sync() } as AppError.Http).code)
        assertEquals(13, sites.sites.first().size)
        server.fault = FaultScenario.BAD_JSON
        assertTrue(errorOf { sites.sync() } is AppError.Parse)
    }

    @Test
    fun `next id continues numbering and inventory is unique`() = runTest {
        auth.login("operator", "Oper2026")
        sites.sync()
        assertEquals("F-14", sites.nextId())
        val unit = sites.find("F-01")!!.genset!!
        assertTrue(sites.inventoryTaken("DGU-0001", 0))
        assertFalse(sites.inventoryTaken("DGU-0001", unit.id))
        assertFalse(sites.inventoryTaken("DGU-0999", 0))
    }

    // ---------- Журнал ----------

    @Test
    fun `scada import skips broken and repeated events`() = runTest {
        auth.login("operator", "Oper2026")
        assertEquals(3, journal.importFromScada()) // четвертий запис пошкоджений
        assertEquals(0, journal.importFromScada())
        assertEquals(3, journal.events.first().size)
    }

    @Test
    fun `file import does not duplicate existing events`() = runTest {
        val event = Fixtures.event(startedAt = now - DAY_MS)
        assertEquals(2, journal.import(listOf(event, event.copy(startedAt = now - 2 * DAY_MS))))
        assertEquals(0, journal.import(listOf(event)))
    }

    @Test
    fun `deleted event can be restored with the same id`() = runTest {
        val id = journal.add(Fixtures.event())
        val saved = journal.events.first().single()
        journal.delete(id)
        assertTrue(journal.events.first().isEmpty())
        journal.restore(saved)
        assertEquals(saved, journal.events.first().single())
    }

    // ---------- Планування ----------

    @Test
    fun `schedule falls back to cache when server is down`() = runTest {
        auth.login("operator", "Oper2026")
        val fresh = planning.schedule("2026-11-30")
        assertFalse(fresh.fromCache)
        server.fault = FaultScenario.OFFLINE
        val cached = planning.schedule("2026-11-30")
        assertTrue(cached.fromCache)
        assertEquals(fresh.data.queues.associate { it.queue to it.windows }, cached.data.queues.associate { it.queue to it.windows })
        assertEquals(AppError.NoInternet, errorOf { planning.schedule("2026-12-25") })
    }

    @Test
    fun `weather is cached for half an hour and used offline`() = runTest {
        assertEquals(1, planning.weather().data.hours.size) // година без температури відкидається
        weather = { throw UnknownHostException() }
        now += 10 * 60_000
        assertFalse(planning.weather().fromCache)
        now += HOUR_MS
        val old = planning.weather()
        assertTrue(old.fromCache)
        assertEquals(-5.0, old.data.hours.single().temperatureC, 1e-9)
    }

    @Test
    fun `weather without cache reports the error`() = runTest {
        weather = { throw UnknownHostException() }
        assertEquals(AppError.NoInternet, errorOf { planning.weather() })
    }
}
