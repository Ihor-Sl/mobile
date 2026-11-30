package ua.kpi.tv32.reservecontrol.domain.sensor

/**
 * Канал вимірювання: сенсор телефона, прикладеного до обладнання під час обходу об'єкта.
 * [validRange] — фізично можливі значення; [alarmAbove] — напрямок порогу (перевищення або падіння нижче).
 */
enum class SensorChannel(
    val label: String,
    val sourceLabel: String,
    val unit: String,
    val validRange: ClosedFloatingPointRange<Double>,
    val defaultThreshold: Double,
    val thresholdRange: ClosedFloatingPointRange<Double>,
    val alarmAbove: Boolean,
    val smoothed: Boolean = true,
) {
    VIBRATION("Вібрація ДГУ", "Акселерометр", "м/с²", 0.0..160.0, 2.0, 0.5..10.0, true),
    ROTATION("Коливання рами", "Гіроскоп", "рад/с", 0.0..35.0, 1.0, 0.1..5.0, true),
    MAGNETIC("Поле силового кабелю", "Магнітометр", "мкТл", 0.0..2000.0, 80.0, 20.0..400.0, true),
    LIGHT("Аварійне освітлення", "Датчик світла", "лк", 0.0..120_000.0, 50.0, 5.0..500.0, false, smoothed = false),
    ROOM_TEMP("Температура приміщення", "Термометр", "°C", -40.0..85.0, 35.0, 15.0..60.0, true, smoothed = false),
    BATTERY_TEMP("Температура батареї", "Батарея телефона", "°C", -20.0..90.0, 40.0, 20.0..60.0, true),
}

/** Стан значення відносно порогу. */
enum class SensorLevel(val label: String) {
    UNKNOWN("Немає даних"),
    NORMAL("Норма"),
    WARNING("Біля порогу"),
    ALARM("Тривога"),
}

data class SensorSample(val channel: SensorChannel, val value: Double, val timeMs: Long = 0)
