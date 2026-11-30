package ua.kpi.tv32.reservecontrol.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.data.local.EnergyHourRow
import ua.kpi.tv32.reservecontrol.data.local.FacilityEntity
import ua.kpi.tv32.reservecontrol.data.local.JournalDao
import ua.kpi.tv32.reservecontrol.data.local.OutageEventEntity
import ua.kpi.tv32.reservecontrol.data.local.PlanningDao
import ua.kpi.tv32.reservecontrol.data.local.ReserveUnitEntity
import ua.kpi.tv32.reservecontrol.data.local.ScheduleWindowEntity
import ua.kpi.tv32.reservecontrol.data.local.SiteDao
import ua.kpi.tv32.reservecontrol.data.local.SiteEntity
import ua.kpi.tv32.reservecontrol.data.local.TelemetryDao
import ua.kpi.tv32.reservecontrol.data.local.TelemetryEntity
import ua.kpi.tv32.reservecontrol.data.local.WeatherHourEntity
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind

// DAO в пам'яті: репозиторії перевіряються без Android і SQLite, самі запити — в androidTest

class FakeSiteDao : SiteDao {
    val facilities = MutableStateFlow<Map<String, FacilityEntity>>(emptyMap())
    val units = MutableStateFlow<List<ReserveUnitEntity>>(emptyList())
    private var nextId = 1L

    private fun site(f: FacilityEntity) = SiteEntity(f, units.value.filter { it.facilityId == f.id })

    override fun observeSites(): Flow<List<SiteEntity>> = facilities.map { m -> m.values.filter { !it.deleted }.sortedBy { it.id }.map(::site) }
    override fun observeSite(id: String): Flow<SiteEntity?> = facilities.map { m -> m[id]?.takeIf { !it.deleted }?.let(::site) }
    override suspend fun find(id: String): SiteEntity? = facilities.value[id]?.takeIf { !it.deleted }?.let(::site)
    override suspend fun allIncludingDeleted(): List<SiteEntity> = facilities.value.values.map(::site)
    override suspend fun allSites(): List<SiteEntity> = facilities.value.values.filter { !it.deleted }.map(::site)
    override suspend fun count(): Int = facilities.value.size
    override suspend fun ids(): List<String> = facilities.value.keys.toList()
    override suspend fun upsertFacility(facility: FacilityEntity) = facilities.update { it + (facility.id to facility) }
    override suspend fun upsertUnit(unit: ReserveUnitEntity): Long {
        val id = if (unit.id == 0L) nextId++ else unit.id
        units.update { list -> list.filter { it.id != id } + unit.copy(id = id) }
        return id
    }
    override suspend fun deleteUnit(unit: ReserveUnitEntity) = units.update { list -> list.filter { it.id != unit.id } }
    override suspend fun deleteUnitsExcept(facilityId: String, keep: List<String>) =
        units.update { list -> list.filter { it.facilityId != facilityId || it.inventory in keep } }
    override suspend fun findUnit(inventory: String): ReserveUnitEntity? = units.value.firstOrNull { it.inventory == inventory }
    private fun change(id: String, transform: (FacilityEntity) -> FacilityEntity) =
        facilities.update { m -> m[id]?.let { m + (id to transform(it)) } ?: m }
    override suspend fun markDeleted(id: String) = change(id) { it.copy(deleted = true, pendingSync = true) }
    override suspend fun unmarkDeleted(id: String) = change(id) { it.copy(deleted = false) }
    override suspend fun remove(id: String) {
        facilities.update { it - id }
        units.update { list -> list.filter { it.facilityId != id } }
    }
    override suspend fun setPending(id: String, pending: Boolean) = change(id) { it.copy(pendingSync = pending) }
    override suspend fun updateStatus(id: String, status: PowerStatus) = change(id) { it.copy(status = status) }
    override suspend fun updateFuel(id: String, fuelL: Double, kind: UnitKind) =
        units.update { list -> list.map { if (it.facilityId == id && it.kind == kind) it.copy(fuelL = fuelL) else it } }
    override suspend fun updateSoc(id: String, soc: Double, kind: UnitKind) =
        units.update { list -> list.map { if (it.facilityId == id && it.kind == kind) it.copy(socPercent = soc) else it } }
}

class FakeJournalDao : JournalDao {
    val rows = MutableStateFlow<List<OutageEventEntity>>(emptyList())
    private var nextId = 1L
    override fun observeAll(): Flow<List<OutageEventEntity>> = rows.map { list -> list.sortedByDescending { it.startedAt } }
    override suspend fun insert(event: OutageEventEntity): Long {
        val id = if (event.id == 0L) nextId++ else event.id
        rows.update { it + event.copy(id = id) }
        return id
    }
    override suspend fun insertAll(events: List<OutageEventEntity>) = events.forEach { insert(it) }
    override suspend fun insertIgnore(event: OutageEventEntity): Long =
        if (event.remoteId != null && rows.value.any { it.remoteId == event.remoteId }) -1 else insert(event)
    override suspend fun update(event: OutageEventEntity) = rows.update { list -> list.map { if (it.id == event.id) event else it } }
    override suspend fun since(from: Long): List<OutageEventEntity> = rows.value.filter { it.startedAt >= from }
    override suspend fun delete(id: Long) = rows.update { list -> list.filter { it.id != id } }
    override suspend fun countSame(facilityId: String, startedAt: Long, durationMin: Int): Int =
        rows.value.count { it.facilityId == facilityId && it.startedAt == startedAt && it.durationMin == durationMin }
}

class FakePlanningDao : PlanningDao {
    val windows = mutableListOf<ScheduleWindowEntity>()
    val hours = mutableListOf<WeatherHourEntity>()
    override suspend fun schedule(date: String): List<ScheduleWindowEntity> = windows.filter { it.date == date }
    override suspend fun insertWindows(items: List<ScheduleWindowEntity>) { windows += items }
    override suspend fun clearSchedule(date: String) { windows.removeAll { it.date == date } }
    override suspend fun weather(): List<WeatherHourEntity> = hours.toList()
    override suspend fun insertWeather(items: List<WeatherHourEntity>) { hours += items }
    override suspend fun clearWeather() = hours.clear()
}

class FakeTelemetryDao : TelemetryDao {
    val rows = mutableListOf<TelemetryEntity>()
    override suspend fun insertAll(readings: List<TelemetryEntity>) { rows += readings }
    override fun observe(facilityId: String, from: Long): Flow<List<TelemetryEntity>> = MutableStateFlow(rows.filter { it.facilityId == facilityId })
    override fun observeEnergy(facilityId: String?, from: Long): Flow<List<EnergyHourRow>> = MutableStateFlow(emptyList())
    override suspend fun lastTimestamp(): Long? = rows.maxOfOrNull { it.timestamp }
    override suspend fun prune(before: Long): Int = 0
}
