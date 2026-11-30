package ua.kpi.tv32.reservecontrol.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.core.error.RetryPolicy
import ua.kpi.tv32.reservecontrol.data.local.AlertDao
import ua.kpi.tv32.reservecontrol.data.local.AttachmentDao
import ua.kpi.tv32.reservecontrol.data.local.JournalDao
import ua.kpi.tv32.reservecontrol.data.local.toDomain
import ua.kpi.tv32.reservecontrol.data.local.toEntity
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.DtoMappers
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository

class JournalRepositoryImpl(
    private val dao: JournalDao,
    private val api: DispatchApi,
    private val retry: RetryPolicy = RetryPolicy(),
) : JournalRepository {
    override val events: Flow<List<OutageEvent>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun add(event: OutageEvent): Long = dao.insert(event.copy(id = 0).toEntity())

    override suspend fun update(event: OutageEvent) = dao.update(event.toEntity())

    override suspend fun delete(id: Long) = dao.delete(id)

    override suspend fun restore(event: OutageEvent) {
        dao.insertIgnore(event.toEntity())
    }

    override suspend fun import(events: List<OutageEvent>): Int {
        var added = 0
        events.forEach { e ->
            val known = e.remoteId == null && dao.countSame(e.facilityId, e.startedAt, e.durationMin) > 0
            if (!known && dao.insertIgnore(e.copy(id = 0).toEntity()) != -1L) added++
        }
        return added
    }

    override suspend fun importFromScada(onRetry: (RetryInfo) -> Unit): Int {
        val remote = retry.execute(onRetry) { api.events() }
        return import(remote.mapNotNull(DtoMappers::event))
    }
}

class AlertRepositoryImpl(private val dao: AlertDao) : AlertRepository {
    override val alerts: Flow<List<Alert>> = dao.observeAll().map { list -> list.map { it.toDomain() } }
    override val activeCount: Flow<Int> = dao.observeActiveCount()
    override suspend fun find(id: Long): Alert? = dao.find(id)?.toDomain()
    override suspend fun hasOpen(key: String): Boolean = dao.countOpen(key) > 0
    override suspend fun insert(alert: Alert): Long = dao.insert(alert.toEntity())
    override suspend fun update(alert: Alert) = dao.update(alert.toEntity())
    override suspend fun clearClosed(): Int = dao.deleteClosed()
}

class AttachmentRepositoryImpl(private val dao: AttachmentDao) : AttachmentRepository {
    override val all: Flow<List<Attachment>> = dao.observeAll().map { list -> list.map { it.toDomain() } }
    override fun attachments(facilityId: String): Flow<List<Attachment>> = dao.observe(facilityId).map { list -> list.map { it.toDomain() } }
    override suspend fun add(attachment: Attachment): Long = dao.insert(attachment.toEntity())
    override suspend fun update(attachment: Attachment) = dao.update(attachment.toEntity())
    override suspend fun delete(attachment: Attachment) = dao.delete(attachment.id)
}
