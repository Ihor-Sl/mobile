package ua.kpi.tv32.reservecontrol.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.data.local.AlertEntity
import ua.kpi.tv32.reservecontrol.data.local.OutageEventEntity
import ua.kpi.tv32.reservecontrol.data.local.ReserveDatabase
import ua.kpi.tv32.reservecontrol.data.local.TelemetryEntity
import ua.kpi.tv32.reservecontrol.data.local.toEntity
import ua.kpi.tv32.reservecontrol.data.sample.SampleData
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource

/** Запити Room на справжній SQLite пристрою. */
@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    private lateinit var db: ReserveDatabase
    private val now = 1_800_000_000_000L
    private val sites = SampleData.sites(now)

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ReserveDatabase::class.java).build()
        sites.take(2).forEach { s -> db.siteDao().replaceSite(s.facility.toEntity(), s.units.map { it.toEntity() }) }
    }

    @After
    fun tearDown() = db.close()

    private fun event(id: String, remote: String? = null) =
        OutageEventEntity(0, id, now, 30, SupplySource.GENSET, OutageCause.GRID_FAILURE, 50.0, 10.0, OutageStatus.OK, "", remote)

    private fun reading(id: String, time: Long, power: Double, source: SupplySource) =
        TelemetryEntity(0, id, time, power, 230.0, 10.0, 50.0, 0.92, source, 100.0, 500.0)

    @Test
    fun siteIsStoredWithUnits() = runBlocking {
        val site = db.siteDao().observeSites().first().first()
        assertEquals("F-01", site.facility.id)
        assertEquals(setOf("DGU-0001", "UPS-0001"), site.units.map { it.inventory }.toSet())
    }

    @Test
    fun upsertDoesNotCascade() = runBlocking {
        db.journalDao().insert(event("F-01"))
        db.siteDao().upsertFacility(sites[0].facility.copy(name = "Нова назва").toEntity())
        assertEquals("Нова назва", db.siteDao().find("F-01")!!.facility.name)
        assertEquals(2, db.siteDao().find("F-01")!!.units.size)
        assertEquals(1, db.journalDao().observeAll().first().size)
    }

    @Test
    fun replaceSiteKeepsUnitIdsAndRemovesMissing() = runBlocking {
        val before = db.siteDao().find("F-01")!!.units.first { it.inventory == "DGU-0001" }
        db.siteDao().replaceSite(sites[0].facility.toEntity(), listOf(sites[0].genset!!.copy(fuelL = 5.0).toEntity()))
        val after = db.siteDao().find("F-01")!!.units.single()
        assertEquals(before.id, after.id)
        assertEquals(5.0, after.fuelL, 1e-9)
    }

    @Test
    fun deletingSiteCascadesAndKeepsAlerts() = runBlocking {
        db.journalDao().insert(event("F-01"))
        db.telemetryDao().insertAll(listOf(reading("F-01", now, 1.0, SupplySource.GRID)))
        val alert = db.alertDao().insert(AlertEntity(0, "k", AlertCategory.ALARM, "t", "x", AlertOrigin.TELEMETRY, "F-01", now, now, AlertStatus.ACTIVE, null, null))
        db.siteDao().remove("F-01")
        assertTrue(db.journalDao().observeAll().first().isEmpty())
        assertNull(db.telemetryDao().lastTimestamp())
        assertNull("тривога лишається без об'єкта", db.alertDao().find(alert)!!.facilityId)
    }

    @Test
    fun remoteEventIsInsertedOnce() = runBlocking {
        assertTrue(db.journalDao().insertIgnore(event("F-01", "SCADA-1")) > 0)
        assertEquals(-1L, db.journalDao().insertIgnore(event("F-01", "SCADA-1")))
        assertTrue("записи без remote_id не конфліктують", db.journalDao().insertIgnore(event("F-01")) > 0 && db.journalDao().insertIgnore(event("F-01")) > 0)
    }

    @Test
    fun energyIsAggregatedByHourAndSource() = runBlocking {
        // Перша година: F-01 40 кВт від мережі та 20 кВт від ДГУ порівну за часом, F-02 — 10 кВт від мережі
        val hour = now / HOUR_MS * HOUR_MS
        db.telemetryDao().insertAll(
            listOf(
                reading("F-01", hour + 1, 40.0, SupplySource.GRID),
                reading("F-01", hour + 2, 20.0, SupplySource.GENSET),
                reading("F-02", hour + 3, 10.0, SupplySource.GRID),
                reading("F-01", hour + HOUR_MS, 30.0, SupplySource.UPS),
            )
        )
        val all = db.telemetryDao().observeEnergy(null, 0).first()
        assertEquals(2, all.size)
        assertEquals(30.0, all[0].gridKwh, 1e-9)   // 40/2 + 10
        assertEquals(10.0, all[0].gensetKwh, 1e-9) // 20/2
        assertEquals(30.0, all[1].upsKwh, 1e-9)
        assertEquals(10.0, db.telemetryDao().observeEnergy("F-02", 0).first().single().gridKwh, 1e-9)
    }

    @Test
    fun alertQueriesUseStatusAndKey() = runBlocking {
        val dao = db.alertDao()
        val id = dao.insert(AlertEntity(0, "F-01:grid", AlertCategory.ALARM, "t", "x", AlertOrigin.TELEMETRY, "F-01", now, now, AlertStatus.ACTIVE, null, null))
        assertEquals(1, dao.observeActiveCount().first())
        assertEquals(1, dao.countOpen("F-01:grid"))
        dao.update(dao.find(id)!!.copy(status = AlertStatus.ACKNOWLEDGED, handledBy = "Олена"))
        assertEquals(0, dao.countOpen("F-01:grid"))
        assertEquals(1, dao.deleteClosed())
    }
}

/** Оновлення бази з версії 1 до версії 2 без втрати даних. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ReserveDatabase::class.java)

    @Test
    fun migrationKeepsAlertsAndAddsWeather() {
        helper.createDatabase(NAME, 1).use { old: SupportSQLiteDatabase ->
            old.execSQL("INSERT INTO alerts (id, condition_key, category, title, text, origin, facility_id, created_at, updated_at, status, snoozed_until) VALUES (7, 'k', 'ALARM', 'Аварія', 'x', 'TELEMETRY', NULL, 1, 1, 'ACTIVE', NULL)")
        }
        helper.runMigrationsAndValidate(NAME, 2, true, ReserveDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT title, handled_by FROM alerts WHERE id = 7").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Аварія", c.getString(0))
                assertTrue(c.isNull(1))
            }
            db.execSQL("INSERT INTO weather_hours (time_ms, temperature_c, wind_ms, fetched_at) VALUES (1, -5.0, 3.0, 2)")
            db.query("SELECT COUNT(*) FROM weather_hours").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
        assertNotNull(helper)
    }

    private companion object {
        const val NAME = "migration-test"
    }
}
