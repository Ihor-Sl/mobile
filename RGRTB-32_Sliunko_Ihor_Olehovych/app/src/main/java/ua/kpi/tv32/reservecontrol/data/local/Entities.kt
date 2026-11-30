package ua.kpi.tv32.reservecontrol.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind

/** Об'єкти. [deleted] — запис приховано, але видалення ще не підтвердив сервер. */
@Entity(tableName = "facilities")
data class FacilityEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: FacilityType,
    val category: ReliabilityCategory,
    val status: PowerStatus,
    val latitude: Double,
    val longitude: Double,
    val address: String,
    val description: String,
    @ColumnInfo(name = "total_load_kw") val totalLoadKw: Double,
    @ColumnInfo(name = "critical_load_kw") val criticalLoadKw: Double,
    val queue: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
    val deleted: Boolean = false,
)

/** Резервні джерела: зв'язок «один об'єкт — багато джерел», видалення об'єкта каскадно видаляє джерела. */
@Entity(
    tableName = "reserve_units",
    foreignKeys = [ForeignKey(FacilityEntity::class, ["id"], ["facility_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("facility_id"), Index("inventory", unique = true)],
)
data class ReserveUnitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "facility_id") val facilityId: String,
    val kind: UnitKind,
    val inventory: String,
    @ColumnInfo(name = "rated_kw") val ratedKw: Double,
    @ColumnInfo(name = "tank_l") val tankL: Double,
    @ColumnInfo(name = "fuel_l") val fuelL: Double,
    @ColumnInfo(name = "full_load_lph") val fullLoadLph: Double,
    @ColumnInfo(name = "battery_kwh") val batteryKwh: Double,
    @ColumnInfo(name = "soc_percent") val socPercent: Double,
    @ColumnInfo(name = "efficiency_percent") val efficiencyPercent: Double,
    @ColumnInfo(name = "engineer_email") val engineerEmail: String,
    @ColumnInfo(name = "serviced_at") val servicedAt: Long,
)

data class SiteEntity(
    @Embedded val facility: FacilityEntity,
    @Relation(parentColumn = "id", entityColumn = "facility_id") val units: List<ReserveUnitEntity>,
)

/** Журнал відключень; унікальний remote_id не дає імпортувати подію SCADA двічі. */
@Entity(
    tableName = "outage_events",
    foreignKeys = [ForeignKey(FacilityEntity::class, ["id"], ["facility_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("facility_id"), Index("started_at"), Index("remote_id", unique = true)],
)
data class OutageEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "facility_id") val facilityId: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "duration_min") val durationMin: Int,
    val source: SupplySource,
    val cause: OutageCause,
    @ColumnInfo(name = "load_kw") val loadKw: Double,
    @ColumnInfo(name = "fuel_l") val fuelL: Double,
    val status: OutageStatus,
    val note: String,
    @ColumnInfo(name = "remote_id") val remoteId: String?,
)

@Entity(
    tableName = "telemetry_readings",
    foreignKeys = [ForeignKey(FacilityEntity::class, ["id"], ["facility_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["facility_id", "timestamp"]), Index("timestamp")],
)
data class TelemetryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "facility_id") val facilityId: String,
    val timestamp: Long,
    val power: Double,
    val voltage: Double,
    val current: Double,
    val frequency: Double,
    @ColumnInfo(name = "power_factor") val powerFactor: Double,
    val source: SupplySource,
    @ColumnInfo(name = "soc_percent") val socPercent: Double,
    @ColumnInfo(name = "fuel_l") val fuelL: Double,
)

@Entity(
    tableName = "alerts",
    foreignKeys = [ForeignKey(FacilityEntity::class, ["id"], ["facility_id"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("facility_id"), Index("status"), Index("condition_key")],
)
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "condition_key") val key: String,
    val category: AlertCategory,
    val title: String,
    val text: String,
    val origin: AlertOrigin,
    @ColumnInfo(name = "facility_id") val facilityId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val status: AlertStatus,
    @ColumnInfo(name = "snoozed_until") val snoozedUntil: Long?,
    /** Хто підтвердив тривогу; стовпець додано в версії 2 бази. */
    @ColumnInfo(name = "handled_by") val handledBy: String?,
)

@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(FacilityEntity::class, ["id"], ["facility_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("facility_id")],
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "facility_id") val facilityId: String,
    val kind: AttachmentKind,
    val title: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    val mime: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val note: String,
)

/** Кеш графіка відключень, отриманого від диспетчерського сервера. */
@Entity(tableName = "schedule_windows", primaryKeys = ["date", "queue", "from_h"])
data class ScheduleWindowEntity(
    val date: String,
    val queue: String,
    @ColumnInfo(name = "from_h") val fromH: Int,
    @ColumnInfo(name = "to_h") val toH: Int,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
)

/** Кеш прогнозу погоди; таблицю додано в версії 2 бази. */
@Entity(tableName = "weather_hours")
data class WeatherHourEntity(
    @PrimaryKey @ColumnInfo(name = "time_ms") val timeMs: Long,
    @ColumnInfo(name = "temperature_c") val temperatureC: Double,
    @ColumnInfo(name = "wind_ms") val windMs: Double,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
)

/** Облікові записи імітаційного сервера: зберігається лише хеш пароля з сіллю. */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val username: String,
    val name: String,
    val email: String,
    val role: Role,
    @ColumnInfo(name = "password_hash") val passwordHash: String,
    val salt: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "audit_log", indices = [Index("time_ms")])
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    val user: String,
    val action: String,
    val success: Boolean,
)

/** Рядок погодинної агрегації телеметрії. */
data class EnergyHourRow(
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    @ColumnInfo(name = "grid_kwh") val gridKwh: Double,
    @ColumnInfo(name = "genset_kwh") val gensetKwh: Double,
    @ColumnInfo(name = "ups_kwh") val upsKwh: Double,
)
