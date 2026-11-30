package ua.kpi.tv32.reservecontrol.domain.model

/** Режим теми. */
enum class ThemeMode(val label: String) {
    SYSTEM("Як у системі"),
    LIGHT("Світла"),
    DARK("Темна"),
}

/** Набір кольорів інтерфейсу. */
enum class ThemePalette(val label: String) {
    ENERGY("Енергетична"),
    DYNAMIC("Material You"),
    CONTRAST("Висока контрастність"),
}

data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.ENERGY,
    val fontScale: Float = 1f,
)

/** Налаштування моніторингу ресурсів телефона. */
data class ResourceSettings(
    val periodMs: Long = 1_000,
    val saver: Boolean = true,
    val cpuWarnPercent: Int = 70,
    val memoryWarnPercent: Int = 85,
)

/** Сценарій відповіді диспетчерського сервера для перевірки обробки помилок. */
enum class FaultScenario(val label: String) {
    NORMAL("Норма"),
    SLOW("Повільна мережа (3 с)"),
    TRANSIENT_503("503 двічі, потім успіх"),
    RATE_LIMIT_429("429 з Retry-After"),
    SERVER_500("500 постійно"),
    BAD_JSON("Некоректний JSON"),
    OFFLINE("Немає з'єднання"),
    EXPIRED_401("Сесію завершено (401)"),
}
