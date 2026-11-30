package ua.kpi.tv32.reservecontrol.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.data.alert.AlertPoster
import ua.kpi.tv32.reservecontrol.data.alert.SnoozeScheduler
import ua.kpi.tv32.reservecontrol.domain.calc.AtsSimulator
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.AuditRecord
import ua.kpi.tv32.reservecontrol.domain.model.DaySchedule
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.Loaded
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageProgress
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.ResourceSettings
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.Session
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.model.TelemetryReading
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.model.UserAccount
import ua.kpi.tv32.reservecontrol.domain.model.WeatherForecast
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository
import ua.kpi.tv32.reservecontrol.domain.repository.EngineEvent
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SyncReport
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel

class FakeSiteRepository(initial: List<Site> = listOf(Fixtures.site())) : SiteRepository {
    val data = MutableStateFlow(initial)
    var syncResult: Result<SyncReport> = Result.success(SyncReport(0, 1, 2))
    var online = true
    var failure: Exception? = null
    val levels = mutableListOf<Triple<String, Double, Double>>()

    override val sites: Flow<List<Site>> = data
    override fun site(id: String): Flow<Site?> = data.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun find(id: String): Site? = data.value.firstOrNull { it.id == id }
    override suspend fun nextId(): String = "F-%02d".format(data.value.size + 1)

    override suspend fun save(facility: Facility): Boolean {
        failure?.let { throw it }
        data.update { list ->
            if (list.any { it.id == facility.id }) list.map { if (it.id == facility.id) it.copy(facility = facility) else it }
            else list + Site(facility, emptyList())
        }
        return online
    }

    override suspend fun delete(id: String): Boolean {
        failure?.let { throw it }
        data.update { list -> list.filter { it.id != id } }
        return online
    }

    override suspend fun saveUnit(unit: ReserveUnit): Boolean {
        failure?.let { throw it }
        data.update { list ->
            list.map { s -> if (s.id != unit.facilityId) s else s.copy(units = s.units.filter { it.id != unit.id || unit.id == 0L } + unit) }
        }
        return online
    }

    override suspend fun deleteUnit(unit: ReserveUnit): Boolean {
        data.update { list -> list.map { s -> s.copy(units = s.units - unit) } }
        return online
    }

    override suspend fun inventoryTaken(inventory: String, exceptId: Long): Boolean =
        data.value.flatMap { it.units }.any { it.inventory == inventory && it.id != exceptId }

    override suspend fun updateStatus(id: String, status: PowerStatus) =
        data.update { list -> list.map { if (it.id == id) it.copy(facility = it.facility.copy(status = status)) else it } }

    override suspend fun updateLevels(id: String, fuelL: Double, socPercent: Double) {
        levels += Triple(id, fuelL, socPercent)
    }

    override suspend fun sync(onRetry: (RetryInfo) -> Unit): SyncReport = syncResult.getOrThrow()
}

class FakeJournalRepository(initial: List<OutageEvent> = emptyList()) : JournalRepository {
    val data = MutableStateFlow(initial)
    var scada: Result<Int> = Result.success(3)
    override val events: Flow<List<OutageEvent>> = data.map { list -> list.sortedByDescending { it.startedAt } }
    override suspend fun add(event: OutageEvent): Long {
        val id = (data.value.maxOfOrNull { it.id } ?: 0) + 1
        data.update { it + event.copy(id = id) }
        return id
    }
    override suspend fun update(event: OutageEvent) = data.update { list -> list.map { if (it.id == event.id) event else it } }
    override suspend fun delete(id: Long) = data.update { list -> list.filter { it.id != id } }
    override suspend fun restore(event: OutageEvent) = data.update { it + event }
    override suspend fun import(events: List<OutageEvent>): Int {
        val fresh = events.filter { e -> data.value.none { it.startedAt == e.startedAt && it.facilityId == e.facilityId } }
        fresh.forEach { add(it) }
        return fresh.size
    }
    override suspend fun importFromScada(onRetry: (RetryInfo) -> Unit): Int = scada.getOrThrow()
}

/** Телеметрія, стан якої задає тест. */
class FakeTelemetry(site: Site = Fixtures.site()) : TelemetryRepository {
    override val configs = MutableStateFlow<Map<String, SiteConfig>>(mapOf(site.id to AtsSimulator.configOf(site)))
    override val live = MutableStateFlow(mapOf(site.id to AtsSimulator().initial(AtsSimulator.configOf(site), Fixtures.NOW)))
    override val events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    val commands = mutableListOf<String>()
    var energyData: List<EnergyHour> = emptyList()

    fun set(id: String = "F-01", transform: (LiveState) -> LiveState) = live.update { it + (id to transform(it.getValue(id))) }
    fun stage(stage: AtsStage, attempt: Int = 0, time: Double = 0.0) = set { it.copy(stage = stage, startAttempt = attempt, stageTime = time) }

    override fun cutGrid(facilityId: String, test: Boolean) {
        commands += if (test) "test" else "cut"
        set(facilityId) { it.copy(gridAvailable = false, outage = OutageProgress(Fixtures.NOW, test)) }
    }
    override fun restoreGrid(facilityId: String) {
        commands += "restore"
        set(facilityId) { it.copy(gridAvailable = true) }
    }
    override fun setUnbalanced(facilityId: String, value: Boolean) = set(facilityId) { it.copy(unbalanced = value) }
    override fun history(facilityId: String, from: Long): Flow<List<TelemetryReading>> = MutableStateFlow(emptyList())
    override fun energy(facilityId: String?, from: Long): Flow<List<EnergyHour>> = MutableStateFlow(energyData)
}

class FakeAlertRepository : AlertRepository {
    val data = MutableStateFlow<List<Alert>>(emptyList())
    override val alerts: Flow<List<Alert>> = data
    override val activeCount: Flow<Int> = data.map { list -> list.count { it.status == AlertStatus.ACTIVE } }
    override suspend fun find(id: Long): Alert? = data.value.firstOrNull { it.id == id }
    override suspend fun hasOpen(key: String): Boolean = data.value.any { it.key == key && it.status != AlertStatus.ACKNOWLEDGED }
    override suspend fun insert(alert: Alert): Long {
        val id = data.value.size + 1L
        data.update { it + alert.copy(id = id) }
        return id
    }
    override suspend fun update(alert: Alert) = data.update { list -> list.map { if (it.id == alert.id) alert else it } }
    override suspend fun clearClosed(): Int {
        val closed = data.value.count { it.status == AlertStatus.ACKNOWLEDGED }
        data.update { list -> list.filter { it.status != AlertStatus.ACKNOWLEDGED } }
        return closed
    }
}

class FakeSettings : SettingsRepository {
    override val appearance = MutableStateFlow(Appearance())
    override val thresholds = MutableStateFlow(Thresholds())
    override val sensorThresholds = MutableStateFlow(SensorChannel.entries.associateWith { it.defaultThreshold })
    override val enabledCategories = MutableStateFlow(AlertCategory.entries.toSet())
    override val resources = MutableStateFlow(ResourceSettings())
    override val fault = MutableStateFlow(FaultScenario.NORMAL)
    override suspend fun setAppearance(value: Appearance) { appearance.value = value }
    override suspend fun setThresholds(value: Thresholds) { thresholds.value = value }
    override suspend fun setSensorThreshold(channel: SensorChannel, value: Double) = sensorThresholds.update { it + (channel to value) }
    override suspend fun setCategoryEnabled(category: AlertCategory, enabled: Boolean) =
        enabledCategories.update { if (enabled) it + category else it - category }
    override suspend fun setResources(value: ResourceSettings) { resources.value = value }
    override suspend fun setFault(value: FaultScenario) { fault.value = value }
}

class FakeAuth : AuthRepository {
    override val session = MutableStateFlow<Session?>(null)
    var stored: Session? = null
    var failure: Exception? = null
    val reports = mutableListOf<Boolean>()
    var userList = listOf(UserAccount("viewer", "Петро Мельник", "v@x.example", Role.VIEWER, 0))

    private fun open(username: String): Session {
        failure?.let { throw it }
        return Session(username, "Користувач", Role.OPERATOR, "t", Long.MAX_VALUE).also { session.value = it }
    }

    override suspend fun restore(): Session? = stored.also { session.value = it }
    override suspend fun login(username: String, password: String): Session = open(username)
    override suspend fun register(username: String, name: String, email: String, password: String): Session = open(username)
    override suspend fun logout() { session.value = null }
    override suspend fun reportAtsTest(facilityId: String, success: Boolean, durationSec: Double) { reports += success }
    override suspend fun audit(): List<AuditRecord> {
        failure?.let { throw it }
        return listOf(AuditRecord(0, "admin", "Вхід", true))
    }
    override suspend fun users(): List<UserAccount> = userList
    override suspend fun setRole(username: String, role: Role) {
        userList = userList.map { if (it.username == username) it.copy(role = role) else it }
    }
}

class FakePlanning : PlanningRepository {
    var schedule: () -> Loaded<DaySchedule> = { Loaded(DaySchedule("2026-11-30", emptyList(), Fixtures.NOW), false) }
    var forecast: () -> Loaded<WeatherForecast> = { throw java.net.UnknownHostException() }
    val dates = mutableListOf<String>()
    override suspend fun schedule(date: String, onRetry: (RetryInfo) -> Unit): Loaded<DaySchedule> {
        dates += date
        return schedule()
    }
    override suspend fun weather(): Loaded<WeatherForecast> = forecast()
}

class FakeAttachments : AttachmentRepository {
    val data = MutableStateFlow<List<Attachment>>(emptyList())
    override val all: Flow<List<Attachment>> = data
    override fun attachments(facilityId: String): Flow<List<Attachment>> = data.map { list -> list.filter { it.facilityId == facilityId } }
    override suspend fun add(attachment: Attachment): Long {
        data.update { it + attachment }
        return 1
    }
    override suspend fun update(attachment: Attachment) = Unit
    override suspend fun delete(attachment: Attachment) = data.update { it - attachment }
}

class RecordingCenter : AlertCenter {
    val raised = mutableListOf<String>()
    val acknowledged = mutableListOf<Long>()
    val snoozed = mutableListOf<Long>()
    override suspend fun raise(key: String, category: AlertCategory, title: String, text: String, origin: AlertOrigin, facilityId: String?): Alert? {
        raised += key
        return Alert(raised.size.toLong(), key, category, title, text, origin, facilityId, 0)
    }
    override suspend fun acknowledge(id: Long, by: String?) { acknowledged += id }
    override suspend fun snooze(id: Long, delayMs: Long) { snoozed += id }
    override suspend fun reactivate(id: Long) = Unit
}

class RecordingPoster : AlertPoster {
    val posted = mutableListOf<Long>()
    val cancelled = mutableListOf<Long>()
    override fun post(alert: Alert) { posted += alert.id }
    override fun cancel(id: Long) { cancelled += id }
}

class RecordingScheduler : SnoozeScheduler {
    val scheduled = mutableListOf<Pair<Long, Long>>()
    override fun schedule(alertId: Long, delayMs: Long) { scheduled += alertId to delayMs }
}
