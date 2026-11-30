package ua.kpi.tv32.reservecontrol.domain.model

/** Тип об'єкта, підключеного до системи аварійного електропостачання. */
enum class FacilityType(val label: String) {
    HOSPITAL("Лікарня"),
    WATER("Водоканал"),
    DATA_CENTER("ЦОД"),
    HEATING("Теплопостачання"),
    SHELTER("Укриття"),
}

/** Категорія надійності електропостачання визначає нормативний час автономної роботи. */
enum class ReliabilityCategory(val label: String, val requiredHours: Double) {
    SPECIAL("I категорія, особлива група", 24.0),
    FIRST("I категорія", 12.0),
    SECOND("II категорія", 4.0),
}

/** Експлуатаційний стан об'єкта. */
enum class PowerStatus(val label: String) {
    GRID("Мережа"),
    RESERVE("На резерві"),
    SERVICE("ТО"),
    FAULT("Аварія"),
}

/** Готовність резерву відносно нормативу автономності. */
enum class Readiness(val label: String) {
    READY("Норма"),
    LIMITED("Увага"),
    CRITICAL("Критично"),
}

/** Географічна точка; домен не залежить від класів Google Maps. */
data class GeoPoint(val latitude: Double, val longitude: Double)

/** Об'єкт системи аварійного електропостачання. */
data class Facility(
    val id: String,
    val name: String,
    val type: FacilityType,
    val category: ReliabilityCategory,
    val status: PowerStatus,
    val location: GeoPoint,
    val address: String,
    val description: String,
    val totalLoadKw: Double,
    val criticalLoadKw: Double,
    /** Черга графіка погодинних відключень, наприклад «3.1». */
    val queue: String,
    val updatedAt: Long,
    /** Зміна збережена локально, але ще не передана диспетчерському серверу. */
    val pendingSync: Boolean = false,
)

enum class UnitKind(val label: String) {
    GENSET("ДГУ"),
    UPS("ДБЖ з АКБ"),
}

/**
 * Резервне джерело об'єкта. Для ДГУ заповнено паливні параметри, для ДБЖ — параметри батареї.
 */
data class ReserveUnit(
    val id: Long,
    val facilityId: String,
    val kind: UnitKind,
    val inventory: String,
    val ratedKw: Double,
    val tankL: Double = 0.0,
    val fuelL: Double = 0.0,
    val fullLoadLph: Double = 0.0,
    val batteryKwh: Double = 0.0,
    val socPercent: Double = 0.0,
    val efficiencyPercent: Double = 94.0,
    val engineerEmail: String = "",
    val servicedAt: Long = 0,
)

/** Об'єкт разом з його резервними джерелами. */
data class Site(val facility: Facility, val units: List<ReserveUnit>) {
    val id: String get() = facility.id
    val genset: ReserveUnit? get() = units.firstOrNull { it.kind == UnitKind.GENSET }
    val ups: ReserveUnit? get() = units.firstOrNull { it.kind == UnitKind.UPS }
    val gensetKw: Double get() = genset?.ratedKw ?: 0.0
}
