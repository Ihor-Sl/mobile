package ua.kpi.tv32.reservecontrol.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind

@Dao
interface SiteDao {
    @Transaction
    @Query("SELECT * FROM facilities WHERE deleted = 0 ORDER BY id")
    fun observeSites(): Flow<List<SiteEntity>>

    @Transaction
    @Query("SELECT * FROM facilities WHERE id = :id AND deleted = 0")
    fun observeSite(id: String): Flow<SiteEntity?>

    @Transaction
    @Query("SELECT * FROM facilities WHERE id = :id AND deleted = 0")
    suspend fun find(id: String): SiteEntity?

    /** Усі записи разом із позначеними на видалення — для синхронізації. */
    @Transaction
    @Query("SELECT * FROM facilities")
    suspend fun allIncludingDeleted(): List<SiteEntity>

    @Transaction
    @Query("SELECT * FROM facilities WHERE deleted = 0 ORDER BY id")
    suspend fun allSites(): List<SiteEntity>

    @Query("SELECT COUNT(*) FROM facilities")
    suspend fun count(): Int

    @Query("SELECT id FROM facilities")
    suspend fun ids(): List<String>

    // Upsert, а не REPLACE: заміна рядка каскадно видалила б журнал і джерела об'єкта
    @Upsert
    suspend fun upsertFacility(facility: FacilityEntity)

    @Upsert
    suspend fun upsertUnit(unit: ReserveUnitEntity): Long

    @Delete
    suspend fun deleteUnit(unit: ReserveUnitEntity)

    @Query("DELETE FROM reserve_units WHERE facility_id = :facilityId AND inventory NOT IN (:keep)")
    suspend fun deleteUnitsExcept(facilityId: String, keep: List<String>)

    @Query("SELECT * FROM reserve_units WHERE inventory = :inventory")
    suspend fun findUnit(inventory: String): ReserveUnitEntity?

    @Query("UPDATE facilities SET deleted = 1, pending_sync = 1 WHERE id = :id")
    suspend fun markDeleted(id: String)

    @Query("UPDATE facilities SET deleted = 0 WHERE id = :id")
    suspend fun unmarkDeleted(id: String)

    @Query("DELETE FROM facilities WHERE id = :id")
    suspend fun remove(id: String)

    @Query("UPDATE facilities SET pending_sync = :pending WHERE id = :id")
    suspend fun setPending(id: String, pending: Boolean)

    @Query("UPDATE facilities SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: PowerStatus)

    @Query("UPDATE reserve_units SET fuel_l = :fuelL WHERE facility_id = :id AND kind = :kind")
    suspend fun updateFuel(id: String, fuelL: Double, kind: UnitKind = UnitKind.GENSET)

    @Query("UPDATE reserve_units SET soc_percent = :soc WHERE facility_id = :id AND kind = :kind")
    suspend fun updateSoc(id: String, soc: Double, kind: UnitKind = UnitKind.UPS)

    @Transaction
    suspend fun updateLevels(id: String, fuelL: Double, soc: Double) {
        updateFuel(id, fuelL)
        updateSoc(id, soc)
    }

    /** Запис об'єкта з джерелами однією транзакцією: спостерігачі не побачать проміжного стану. */
    @Transaction
    suspend fun replaceSite(facility: FacilityEntity, units: List<ReserveUnitEntity>) {
        upsertFacility(facility)
        deleteUnitsExcept(facility.id, units.map { it.inventory })
        units.forEach { u -> upsertUnit(u.copy(id = findUnit(u.inventory)?.id ?: 0)) }
    }
}

@Dao
interface JournalDao {
    @Query("SELECT * FROM outage_events ORDER BY started_at DESC")
    fun observeAll(): Flow<List<OutageEventEntity>>

    @Insert
    suspend fun insert(event: OutageEventEntity): Long

    @Insert
    suspend fun insertAll(events: List<OutageEventEntity>)

    /** Подія з уже відомим remote_id ігнорується: повертається −1. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(event: OutageEventEntity): Long

    @Update
    suspend fun update(event: OutageEventEntity)

    @Query("SELECT * FROM outage_events WHERE started_at >= :from")
    suspend fun since(from: Long): List<OutageEventEntity>

    @Query("DELETE FROM outage_events WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM outage_events WHERE facility_id = :facilityId AND started_at = :startedAt AND duration_min = :durationMin")
    suspend fun countSame(facilityId: String, startedAt: Long, durationMin: Int): Int
}

@Dao
interface TelemetryDao {
    @Insert
    suspend fun insertAll(readings: List<TelemetryEntity>)

    @Query("SELECT * FROM telemetry_readings WHERE facility_id = :facilityId AND timestamp >= :from ORDER BY timestamp")
    fun observe(facilityId: String, from: Long): Flow<List<TelemetryEntity>>

    /** Середня потужність за годину чисельно дорівнює енергії за цю годину; частка джерела — за кількістю вимірювань. */
    @Query(
        """
        SELECT time_ms, SUM(grid) AS grid_kwh, SUM(genset) AS genset_kwh, SUM(ups) AS ups_kwh FROM (
            SELECT (timestamp / 3600000) * 3600000 AS time_ms,
                   SUM(CASE WHEN source = 'GRID' THEN power ELSE 0 END) / COUNT(*) AS grid,
                   SUM(CASE WHEN source = 'GENSET' THEN power ELSE 0 END) / COUNT(*) AS genset,
                   SUM(CASE WHEN source = 'UPS' THEN power ELSE 0 END) / COUNT(*) AS ups
            FROM telemetry_readings
            WHERE timestamp >= :from AND (:facilityId IS NULL OR facility_id = :facilityId)
            GROUP BY time_ms, facility_id
        ) GROUP BY time_ms ORDER BY time_ms
        """
    )
    fun observeEnergy(facilityId: String?, from: Long): Flow<List<EnergyHourRow>>

    @Query("SELECT MAX(timestamp) FROM telemetry_readings")
    suspend fun lastTimestamp(): Long?

    @Query("DELETE FROM telemetry_readings WHERE timestamp < :before")
    suspend fun prune(before: Long): Int
}

@Dao
interface AlertDao {
    @Query("SELECT * FROM alerts ORDER BY created_at DESC")
    fun observeAll(): Flow<List<AlertEntity>>

    @Query("SELECT COUNT(*) FROM alerts WHERE status = 'ACTIVE'")
    fun observeActiveCount(): Flow<Int>

    @Query("SELECT * FROM alerts WHERE id = :id")
    suspend fun find(id: Long): AlertEntity?

    @Query("SELECT COUNT(*) FROM alerts WHERE condition_key = :key AND status != 'ACKNOWLEDGED'")
    suspend fun countOpen(key: String): Int

    @Insert
    suspend fun insert(alert: AlertEntity): Long

    @Update
    suspend fun update(alert: AlertEntity)

    @Query("DELETE FROM alerts WHERE status = 'ACKNOWLEDGED'")
    suspend fun deleteClosed(): Int
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE facility_id = :facilityId ORDER BY created_at DESC")
    fun observe(facilityId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments ORDER BY created_at DESC")
    fun observeAll(): Flow<List<AttachmentEntity>>

    @Insert
    suspend fun insert(attachment: AttachmentEntity): Long

    @Update
    suspend fun update(attachment: AttachmentEntity)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PlanningDao {
    @Query("SELECT * FROM schedule_windows WHERE date = :date ORDER BY queue, from_h")
    suspend fun schedule(date: String): List<ScheduleWindowEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWindows(items: List<ScheduleWindowEntity>)

    @Query("DELETE FROM schedule_windows WHERE date = :date")
    suspend fun clearSchedule(date: String)

    @Transaction
    suspend fun replaceSchedule(date: String, items: List<ScheduleWindowEntity>) {
        clearSchedule(date)
        insertWindows(items)
    }

    @Query("SELECT * FROM weather_hours ORDER BY time_ms")
    suspend fun weather(): List<WeatherHourEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWeather(items: List<WeatherHourEntity>)

    @Query("DELETE FROM weather_hours")
    suspend fun clearWeather()

    @Transaction
    suspend fun replaceWeather(items: List<WeatherHourEntity>) {
        clearWeather()
        insertWeather(items)
    }
}

/** Таблиці імітаційного сервера. Виклики синхронні, бо виконуються в потоці OkHttp. */
@Dao
interface ServerDao {
    @Query("SELECT * FROM accounts WHERE username = :username")
    fun account(username: String): AccountEntity?

    @Query("SELECT * FROM accounts ORDER BY created_at")
    fun accounts(): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAccount(account: AccountEntity): Long

    @Query("UPDATE accounts SET role = :role WHERE username = :username")
    fun updateRole(username: String, role: Role): Int

    @Insert
    fun insertAudit(entry: AuditEntity)

    @Query("SELECT * FROM audit_log ORDER BY time_ms DESC, id DESC LIMIT :limit")
    fun audit(limit: Int): List<AuditEntity>
}
