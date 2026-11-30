package ua.kpi.tv32.reservecontrol.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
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
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel

/** Підсумок синхронізації реєстру з диспетчерським сервером. */
data class SyncReport(val pushed: Int, val added: Int, val updated: Int)

/** Реєстр об'єктів і резервних джерел; єдине джерело істини — локальна база (offline-first). */
interface SiteRepository {
    val sites: Flow<List<Site>>
    fun site(id: String): Flow<Site?>
    suspend fun find(id: String): Site?
    suspend fun nextId(): String

    /** Зберігає локально й пробує передати на сервер; true — сервер підтвердив. */
    suspend fun save(facility: Facility): Boolean
    suspend fun delete(id: String): Boolean
    suspend fun saveUnit(unit: ReserveUnit): Boolean
    suspend fun deleteUnit(unit: ReserveUnit): Boolean
    suspend fun inventoryTaken(inventory: String, exceptId: Long): Boolean
    suspend fun updateStatus(id: String, status: PowerStatus)
    suspend fun updateLevels(id: String, fuelL: Double, socPercent: Double)
    suspend fun sync(onRetry: (RetryInfo) -> Unit = {}): SyncReport
}

/** Журнал відключень. */
interface JournalRepository {
    val events: Flow<List<OutageEvent>>
    suspend fun add(event: OutageEvent): Long
    suspend fun update(event: OutageEvent)
    suspend fun delete(id: Long)
    suspend fun restore(event: OutageEvent)

    /** Додає записи, пропускаючи вже наявні; повертає кількість нових. */
    suspend fun import(events: List<OutageEvent>): Int
    suspend fun importFromScada(onRetry: (RetryInfo) -> Unit = {}): Int
}

/** Події моделі телеметрії. */
sealed interface EngineEvent {
    val facilityId: String

    data class StageChanged(override val facilityId: String, val stage: AtsStage, val test: Boolean) : EngineEvent
    data class LevelsChanged(override val facilityId: String, val fuelL: Double, val socPercent: Double) : EngineEvent
    data class OutageFinished(override val facilityId: String, val progress: OutageProgress, val state: LiveState) : EngineEvent
}

/** Жива телеметрія об'єктів і команди керування. */
interface TelemetryRepository {
    val live: StateFlow<Map<String, LiveState>>
    val configs: StateFlow<Map<String, SiteConfig>>
    val events: SharedFlow<EngineEvent>
    fun cutGrid(facilityId: String, test: Boolean = false)
    fun restoreGrid(facilityId: String)
    fun setUnbalanced(facilityId: String, value: Boolean)
    fun history(facilityId: String, from: Long): Flow<List<TelemetryReading>>

    /** Погодинна енергія: [facilityId] = null — усі об'єкти разом. */
    fun energy(facilityId: String?, from: Long): Flow<List<EnergyHour>>
}

interface AlertRepository {
    val alerts: Flow<List<Alert>>
    val activeCount: Flow<Int>
    suspend fun find(id: Long): Alert?
    suspend fun hasOpen(key: String): Boolean
    suspend fun insert(alert: Alert): Long
    suspend fun update(alert: Alert)
    suspend fun clearClosed(): Int
}

interface AuthRepository {
    val session: StateFlow<Session?>
    suspend fun restore(): Session?
    suspend fun login(username: String, password: String): Session
    suspend fun register(username: String, name: String, email: String, password: String): Session
    suspend fun logout()
    suspend fun reportAtsTest(facilityId: String, success: Boolean, durationSec: Double)
    suspend fun audit(): List<AuditRecord>
    suspend fun users(): List<UserAccount>
    suspend fun setRole(username: String, role: Role)
}

/** Графік відключень і прогноз погоди з кешем на випадок відсутності мережі. */
interface PlanningRepository {
    suspend fun schedule(date: String, onRetry: (RetryInfo) -> Unit = {}): Loaded<DaySchedule>
    suspend fun weather(): Loaded<WeatherForecast>
}

interface AttachmentRepository {
    fun attachments(facilityId: String): Flow<List<Attachment>>
    val all: Flow<List<Attachment>>
    suspend fun add(attachment: Attachment): Long
    suspend fun update(attachment: Attachment)
    suspend fun delete(attachment: Attachment)
}

interface SettingsRepository {
    val appearance: Flow<Appearance>
    val thresholds: Flow<Thresholds>
    val sensorThresholds: Flow<Map<SensorChannel, Double>>
    val enabledCategories: Flow<Set<AlertCategory>>
    val resources: Flow<ResourceSettings>
    val fault: Flow<FaultScenario>
    suspend fun setAppearance(value: Appearance)
    suspend fun setThresholds(value: Thresholds)
    suspend fun setSensorThreshold(channel: SensorChannel, value: Double)
    suspend fun setCategoryEnabled(category: AlertCategory, enabled: Boolean)
    suspend fun setResources(value: ResourceSettings)
    suspend fun setFault(value: FaultScenario)
}

/** Створення тривог і зміна їхнього стану (екран, шторка сповіщень і фонові задачі діють однаково). */
interface AlertCenter {
    suspend fun raise(key: String, category: AlertCategory, title: String, text: String, origin: AlertOrigin, facilityId: String?): Alert?
    suspend fun acknowledge(id: Long, by: String?)
    suspend fun snooze(id: Long, delayMs: Long = SNOOZE_MS)
    suspend fun reactivate(id: Long)

    companion object {
        const val SNOOZE_MS = 60_000L
    }
}
