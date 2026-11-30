package ua.kpi.tv32.reservecontrol.core.error

/**
 * Типи помилок застосунку. Інтерфейс показує лише [title] і [message] і не знає про винятки Retrofit чи Room.
 * [retryable] — чи має сенс автоматичний повтор (тимчасова проблема мережі або сервера).
 */
sealed class AppError(val title: String, val message: String, val retryable: Boolean) {

    data object NoInternet : AppError("Немає з'єднання", "Перевірте Wi-Fi або мобільні дані", false)

    data object Timeout : AppError("Час очікування вичерпано", "Сервер не відповів вчасно", true)

    class Network(detail: String?) : AppError("Помилка мережі", "З'єднання перервано${detail?.let { ": $it" } ?: ""}", true)

    /** Сервер відповів HTTP-кодом помилки; [reason] — машинний код із тіла відповіді. */
    class Http(val code: Int, val reason: String?, serverMessage: String?, val retryAfterSec: Long?) : AppError(
        "Помилка $code",
        serverMessage?.takeIf { it.isNotBlank() } ?: messageFor(code, retryAfterSec),
        code == 408 || code == 429 || code >= 500,
    )

    class Parse(detail: String?) : AppError(
        "Некоректна відповідь",
        "Сервер повернув дані в неочікуваному форматі${detail?.let { " ($it)" } ?: ""}",
        false,
    )

    class Storage(detail: String?) : AppError("Помилка сховища", detail ?: "Не вдалося записати дані на пристрій", false)

    class Unknown(detail: String?) : AppError("Непередбачена помилка", detail ?: "Спробуйте ще раз", false)

    companion object {
        fun messageFor(code: Int, retryAfterSec: Long? = null) = when (code) {
            400 -> "Некоректний запит: перевірте введені дані"
            401 -> "Сесія завершилась, увійдіть повторно"
            403 -> "Недостатньо прав для цієї операції"
            404 -> "Ресурс не знайдено на сервері"
            409 -> "Такий запис уже існує"
            429 -> "Забагато запитів, повторіть через ${retryAfterSec ?: 1} с"
            in 500..599 -> "Сервер тимчасово недоступний"
            else -> "Помилка запиту (код $code)"
        }
    }
}

/** Виняток із уже класифікованою помилкою. */
class AppException(val error: AppError) : Exception(error.message)
