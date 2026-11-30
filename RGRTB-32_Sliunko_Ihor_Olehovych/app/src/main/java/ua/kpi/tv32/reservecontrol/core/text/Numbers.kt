package ua.kpi.tv32.reservecontrol.core.text

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** Форматування чисел для інтерфейсу: десяткова кома, без зайвого «,0» для цілих. */
fun Double.fmt(decimals: Int = 1): String {
    if (!isFinite()) return "—"
    val whole = decimals == 0 || (this == floor(this) && abs(this) < 1e9)
    return String.format(Locale.ROOT, if (whole) "%.0f" else "%.${decimals}f", this).replace('.', ',')
}

/** Форматування з фіксованою кількістю знаків (для таблиць і шкал, де ширина не має «стрибати»). */
fun Double.fixed(decimals: Int): String =
    if (!isFinite()) "—" else String.format(Locale.ROOT, "%.${decimals}f", this).replace('.', ',')

/** Великі числа з відокремленням тисяч нерозривним пропуском: 127 125. */
fun Double.grouped(): String {
    val digits = fixed(0)
    val sign = if (digits.startsWith("-")) "-" else ""
    return sign + digits.removePrefix("-").reversed().chunked(3).joinToString("\u00A0").reversed()
}

/** Розбір числа з поля введення: кома й пробіли допускаються, NaN та нескінченність відкидаються. */
fun parseNumber(text: String): Double? =
    text.trim().replace(" ", "").replace("\u00A0", "").replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/** Розмір файлу: 834 Б, 12,4 КБ, 3,1 МБ. */
fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024L * 1024 -> "${(bytes / 1024.0).fixed(1)} КБ"
    bytes < 1024L * 1024 * 1024 -> "${(bytes / 1024.0 / 1024.0).fixed(1)} МБ"
    else -> "${(bytes / 1024.0 / 1024.0 / 1024.0).fixed(2)} ГБ"
}

fun <T> Set<T>.toggled(value: T): Set<T> = if (value in this) this - value else this + value

/** Значення enum за назвою або [default], якщо назва невідома (наприклад, після оновлення застосунку). */
inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
