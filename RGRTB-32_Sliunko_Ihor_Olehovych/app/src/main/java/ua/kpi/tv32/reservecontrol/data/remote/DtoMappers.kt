package ua.kpi.tv32.reservecontrol.data.remote

import ua.kpi.tv32.reservecontrol.core.text.enumOr
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.QueueSchedule
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import ua.kpi.tv32.reservecontrol.domain.model.UserAccount

/** Перетворення відповідей сервера: записи без обов'язкових полів відкидаються, а не «валять» увесь екран. */
object DtoMappers {

    fun site(d: SiteDto): Site? {
        val id = d.id?.takeIf { it.isNotBlank() } ?: return null
        val name = d.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val total = d.totalLoadKw?.takeIf { it > 0 } ?: return null
        val facility = Facility(
            id = id,
            name = name,
            type = enumOr(d.type, FacilityType.HOSPITAL),
            category = enumOr(d.category, ReliabilityCategory.SECOND),
            status = enumOr(d.status, PowerStatus.GRID),
            location = GeoPoint(d.latitude ?: return null, d.longitude ?: return null),
            address = d.address.orEmpty(),
            description = d.description.orEmpty(),
            totalLoadKw = total,
            criticalLoadKw = (d.criticalLoadKw ?: total).coerceIn(0.5, total),
            queue = d.queue ?: "1.1",
            updatedAt = d.updatedAt ?: 0,
        )
        return Site(facility, d.units.orEmpty().mapNotNull { unit(id, it) })
    }

    private fun unit(facilityId: String, d: UnitDto): ReserveUnit? {
        val kind = UnitKind.entries.firstOrNull { it.name == d.kind } ?: return null
        val inventory = d.inventory?.takeIf { it.isNotBlank() } ?: return null
        val rated = d.ratedKw?.takeIf { it > 0 } ?: return null
        val tank = d.tankL ?: 0.0
        return ReserveUnit(
            0, facilityId, kind, inventory, rated, tank, (d.fuelL ?: 0.0).coerceIn(0.0, tank), d.fullLoadLph ?: 0.0,
            d.batteryKwh ?: 0.0, (d.socPercent ?: 0.0).coerceIn(
                0.0,
                100.0,
            ), d.efficiencyPercent ?: 94.0, d.engineerEmail.orEmpty(), d.servicedAt ?: 0,
        )
    }

    fun dto(s: Site) = SiteDto(
        s.facility.id, s.facility.name, s.facility.type.name, s.facility.category.name, s.facility.status.name,
        s.facility.location.latitude, s.facility.location.longitude, s.facility.address, s.facility.description,
        s.facility.totalLoadKw, s.facility.criticalLoadKw, s.facility.queue, s.facility.updatedAt,
        s.units.map { u ->
            UnitDto(
                u.kind.name,
                u.inventory,
                u.ratedKw,
                u.tankL,
                u.fuelL,
                u.fullLoadLph,
                u.batteryKwh,
                u.socPercent,
                u.efficiencyPercent,
                u.engineerEmail,
                u.servicedAt,
            )
        },
    )

    fun queue(d: QueueDto): QueueSchedule? {
        val name = d.queue ?: return null
        val windows = d.windows.orEmpty().mapNotNull { w ->
            val from = w.fromH ?: return@mapNotNull null
            val to = w.toH ?: return@mapNotNull null
            if (from in 0..23 && to in (from + 1)..24) OutageWindow(from, to) else null
        }
        return QueueSchedule(name, windows.sortedBy { it.fromH })
    }

    fun event(d: ScadaEventDto): OutageEvent? {
        val event = OutageEvent(
            facilityId = d.facilityId ?: return null,
            startedAt = d.startedAt ?: return null,
            durationMin = d.durationMin ?: return null,
            source = enumOr(d.source, SupplySource.GENSET),
            cause = enumOr(d.cause, OutageCause.GRID_FAILURE),
            loadKw = d.loadKw ?: 0.0,
            fuelL = d.fuelL ?: 0.0,
            status = enumOr(d.status, OutageStatus.OK),
            note = d.note.orEmpty(),
            remoteId = d.remoteId ?: return null,
        )
        return event.takeIf { it.problems().isEmpty() }
    }

    fun user(d: UserDto): UserAccount? {
        val username = d.username ?: return null
        return UserAccount(username, d.name.orEmpty(), d.email.orEmpty(), enumOr(d.role, Role.VIEWER), d.createdAt ?: 0)
    }
}
