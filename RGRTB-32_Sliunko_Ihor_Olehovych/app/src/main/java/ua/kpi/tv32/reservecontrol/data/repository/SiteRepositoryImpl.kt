package ua.kpi.tv32.reservecontrol.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.core.error.RetryPolicy
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.data.local.SiteDao
import ua.kpi.tv32.reservecontrol.data.local.toDomain
import ua.kpi.tv32.reservecontrol.data.local.toEntity
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.DtoMappers
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SyncReport

/**
 * Offline-first реєстр: інтерфейс завжди читає Room, зміни спочатку записуються локально,
 * а потім передаються на сервер. Непередані записи позначаються pending_sync і надсилаються під час синхронізації.
 */
class SiteRepositoryImpl(
    private val dao: SiteDao,
    private val api: DispatchApi,
    private val now: () -> Long = System::currentTimeMillis,
    private val retry: RetryPolicy = RetryPolicy(),
) : SiteRepository {
    private val mutex = Mutex()

    override val sites: Flow<List<Site>> = dao.observeSites().map { list -> list.map { it.toDomain() } }

    override fun site(id: String): Flow<Site?> = dao.observeSite(id).map { it?.toDomain() }

    override suspend fun find(id: String): Site? = dao.find(id)?.toDomain()

    override suspend fun nextId(): String {
        val max = dao.ids().mapNotNull { it.removePrefix("F-").toIntOrNull() }.maxOrNull() ?: 0
        return "F-%02d".format(max + 1)
    }

    override suspend fun save(facility: Facility): Boolean {
        dao.upsertFacility(facility.copy(updatedAt = now(), pendingSync = true).toEntity())
        return push(facility.id)
    }

    override suspend fun delete(id: String): Boolean {
        dao.markDeleted(id)
        val result = runSafely { api.deleteFacility(id) }
        checkAccess(result) { dao.unmarkDeleted(id) }
        if (result.isSuccess) dao.remove(id)
        return result.isSuccess
    }

    override suspend fun saveUnit(unit: ReserveUnit): Boolean {
        dao.upsertUnit(unit.toEntity())
        return touch(unit.facilityId)
    }

    override suspend fun deleteUnit(unit: ReserveUnit): Boolean {
        dao.deleteUnit(unit.toEntity())
        return touch(unit.facilityId)
    }

    override suspend fun inventoryTaken(inventory: String, exceptId: Long): Boolean =
        dao.findUnit(inventory)?.let { it.id != exceptId } ?: false

    override suspend fun updateStatus(id: String, status: PowerStatus) = dao.updateStatus(id, status)

    override suspend fun updateLevels(id: String, fuelL: Double, socPercent: Double) = dao.updateLevels(id, fuelL, socPercent)

    /**
     * Синхронізація: 1) надсилаються локальні зміни й видалення; 2) завантажується реєстр сервера;
     * 3) новіший запис (updated_at) перемагає, але непередані локальні зміни сервер не перезаписує.
     */
    override suspend fun sync(onRetry: (RetryInfo) -> Unit): SyncReport = mutex.withLock {
        val pushed = pushPending(onRetry)
        val remote = retry.execute(onRetry) { api.facilities() }.mapNotNull(DtoMappers::site)
        val local = dao.allIncludingDeleted().associateBy { it.facility.id }
        var added = 0
        var updated = 0
        remote.forEach { r ->
            val mine = local[r.id]?.facility
            when {
                mine == null -> added++
                mine.deleted || mine.pendingSync || r.facility.updatedAt <= mine.updatedAt -> return@forEach
                else -> updated++
            }
            dao.replaceSite(r.facility.toEntity(), r.units.map { it.toEntity() })
        }
        SyncReport(pushed, added, updated)
    }

    private suspend fun pushPending(onRetry: (RetryInfo) -> Unit): Int {
        var pushed = 0
        dao.allIncludingDeleted().filter { it.facility.deleted || it.facility.pendingSync }.forEach { item ->
            val id = item.facility.id
            retry.execute(onRetry) {
                if (item.facility.deleted) api.deleteFacility(id) else api.saveFacility(id, DtoMappers.dto(item.toDomain()))
            }
            if (item.facility.deleted) dao.remove(id) else dao.setPending(id, false)
            pushed++
        }
        return pushed
    }

    private suspend fun touch(facilityId: String): Boolean {
        val site = find(facilityId) ?: return false
        return save(site.facility)
    }

    private suspend fun push(id: String): Boolean {
        val site = find(id) ?: return false
        val result = runSafely { api.saveFacility(id, DtoMappers.dto(site)) }
        checkAccess(result) {}
        if (result.isSuccess) dao.setPending(id, false)
        return result.isSuccess
    }

    /** Брак прав або завершена сесія — не «офлайн»: зміну не можна відкласти, про неї повідомляє інтерфейс. */
    private suspend fun checkAccess(result: Result<*>, rollback: suspend () -> Unit) {
        val error = result.appError as? AppError.Http ?: return
        if (error.code == 401 || error.code == 403) {
            rollback()
            throw AppException(error)
        }
    }
}
