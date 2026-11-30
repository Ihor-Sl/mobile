package ua.kpi.tv32.reservecontrol.domain.model

/** Категорія тривоги; кожна має власний канал сповіщень із пріоритетом. */
enum class AlertCategory(val label: String, val channelId: String, val description: String) {
    ALARM("Аварії", "alarm", "Відключення мережі, збій АВР, розряд АКБ: звук і спливаюче сповіщення"),
    WARNING("Попередження", "warning", "Наближення параметрів до порогів, низький запас палива"),
    REMINDER("Нагадування", "reminder", "Планові перевірки ДГУ та АКБ за розкладом"),
}

enum class AlertStatus(val label: String) {
    ACTIVE("Активна"),
    SNOOZED("Відкладена"),
    ACKNOWLEDGED("Підтверджена"),
}

enum class AlertOrigin(val label: String) {
    TELEMETRY("Телеметрія"),
    SENSOR("Сенсор телефона"),
    SCHEDULE("Розклад"),
}

/** Тривога. [key] позначає умову: поки вона не зникла, повторна тривога з тим самим ключем не створюється. */
data class Alert(
    val id: Long = 0,
    val key: String,
    val category: AlertCategory,
    val title: String,
    val text: String,
    val origin: AlertOrigin,
    val facilityId: String?,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val status: AlertStatus = AlertStatus.ACTIVE,
    val snoozedUntil: Long? = null,
    val handledBy: String? = null,
)

/** Пороги, за якими формуються тривоги телеметрії. */
data class Thresholds(
    val voltageDeviationPercent: Double = 10.0,
    val batteryWarnPercent: Double = 40.0,
    val batteryCriticalPercent: Double = 20.0,
    val fuelWarnHours: Double = 8.0,
    val unbalancePercent: Double = 4.0,
    val batteryTempC: Double = 40.0,
)

enum class AlarmLevel(val label: String) {
    NORMAL("Норма"),
    WARNING("Попередження"),
    CRITICAL("Аварія"),
}

/** Поточне порушення, виявлене за телеметрією об'єкта. */
data class Alarm(val code: String, val level: AlarmLevel, val message: String)
