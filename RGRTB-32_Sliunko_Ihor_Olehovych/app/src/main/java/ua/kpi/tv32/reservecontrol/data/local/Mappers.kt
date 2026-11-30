package ua.kpi.tv32.reservecontrol.data.local

import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.TelemetryReading

// Перетворення між таблицями Room і доменними моделями: зміна схеми бази не зачіпає бізнес-логіку

fun FacilityEntity.toDomain() = Facility(
    id, name, type, category, status, GeoPoint(latitude, longitude), address, description,
    totalLoadKw, criticalLoadKw, queue, updatedAt, pendingSync,
)

fun Facility.toEntity(deleted: Boolean = false) = FacilityEntity(
    id, name, type, category, status, location.latitude, location.longitude, address, description,
    totalLoadKw, criticalLoadKw, queue, updatedAt, pendingSync, deleted,
)

fun ReserveUnitEntity.toDomain() = ReserveUnit(
    id, facilityId, kind, inventory, ratedKw, tankL, fuelL, fullLoadLph, batteryKwh, socPercent, efficiencyPercent, engineerEmail, servicedAt,
)

fun ReserveUnit.toEntity() = ReserveUnitEntity(
    id, facilityId, kind, inventory, ratedKw, tankL, fuelL, fullLoadLph, batteryKwh, socPercent, efficiencyPercent, engineerEmail, servicedAt,
)

fun SiteEntity.toDomain() = Site(facility.toDomain(), units.sortedBy { it.kind }.map { it.toDomain() })

fun OutageEventEntity.toDomain() = OutageEvent(id, facilityId, startedAt, durationMin, source, cause, loadKw, fuelL, status, note, remoteId)

fun OutageEvent.toEntity() = OutageEventEntity(id, facilityId, startedAt, durationMin, source, cause, loadKw, fuelL, status, note, remoteId)

fun TelemetryEntity.toDomain() = TelemetryReading(
    facilityId,
    timestamp,
    power,
    voltage,
    current,
    frequency,
    powerFactor,
    source,
    socPercent,
    fuelL,
)

fun TelemetryReading.toEntity() = TelemetryEntity(
    0,
    facilityId,
    timestamp,
    power,
    voltage,
    current,
    frequency,
    powerFactor,
    source,
    socPercent,
    fuelL,
)

fun AlertEntity.toDomain() = Alert(
    id,
    key,
    category,
    title,
    text,
    origin,
    facilityId,
    createdAt,
    updatedAt,
    status,
    snoozedUntil,
    handledBy,
)

fun Alert.toEntity() = AlertEntity(
    id,
    key,
    category,
    title,
    text,
    origin,
    facilityId,
    createdAt,
    updatedAt,
    status,
    snoozedUntil,
    handledBy,
)

fun AttachmentEntity.toDomain() = Attachment(id, facilityId, kind, title, fileName, mime, sizeBytes, createdAt, note)

fun Attachment.toEntity() = AttachmentEntity(id, facilityId, kind, title, fileName, mime, sizeBytes, createdAt, note)

fun EnergyHourRow.toDomain() = EnergyHour(timeMs, gridKwh, gensetKwh, upsKwh)
