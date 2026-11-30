package ua.kpi.tv32.reservecontrol.testing

import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import java.util.Calendar

/** Об'єкти та події для тестів із «круглими» параметрами, які легко перевірити вручну. */
object Fixtures {
    /** 30.11.2026 12:00 за місцевим часом. */
    val NOW: Long = at(2026, 11, 30, 12, 0)

    fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, hour, minute)
    }.timeInMillis

    fun facility(
        id: String = "F-01",
        name: String = "Лікарня",
        total: Double = 100.0,
        critical: Double = 50.0,
        category: ReliabilityCategory = ReliabilityCategory.SPECIAL,
        status: PowerStatus = PowerStatus.GRID,
        type: FacilityType = FacilityType.HOSPITAL,
        location: GeoPoint = GeoPoint(50.45, 30.52),
        queue: String = "1.1",
        updatedAt: Long = NOW,
    ) = Facility(id, name, type, category, status, location, "вул. Тестова, 1", "", total, critical, queue, updatedAt)

    fun genset(id: String = "F-01", rated: Double = 200.0, tank: Double = 1000.0, fuel: Double = 650.0, rate: Double = 50.0) =
        ReserveUnit(1, id, UnitKind.GENSET, "DGU-0001", rated, tank, fuel, rate)

    fun ups(id: String = "F-01", rated: Double = 80.0, capacity: Double = 100.0, soc: Double = 100.0, efficiency: Double = 100.0) =
        ReserveUnit(2, id, UnitKind.UPS, "UPS-0001", rated, batteryKwh = capacity, socPercent = soc, efficiencyPercent = efficiency)

    /** 100 кВт, ДГУ 200 кВт (50 л/год) → витрата 32,5 л/год, 650 л = 20 год; АКБ 80 кВт·год = 0,8 год. */
    fun site(facility: Facility = facility(), genset: ReserveUnit? = genset(facility.id), ups: ReserveUnit? = ups(facility.id)) =
        Site(facility, listOfNotNull(genset, ups))

    fun event(
        id: Long = 1,
        facilityId: String = "F-01",
        startedAt: Long = NOW,
        minutes: Int = 60,
        source: SupplySource = SupplySource.GENSET,
        cause: OutageCause = OutageCause.GRID_FAILURE,
        load: Double = 100.0,
        fuel: Double = 30.0,
        status: OutageStatus = OutageStatus.OK,
        note: String = "",
        remoteId: String? = null,
    ) = OutageEvent(id, facilityId, startedAt, minutes, source, cause, load, if (source == SupplySource.GENSET) fuel else 0.0, status, note, remoteId)
}
