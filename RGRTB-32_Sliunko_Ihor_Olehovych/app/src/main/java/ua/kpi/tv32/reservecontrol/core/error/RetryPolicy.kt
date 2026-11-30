package ua.kpi.tv32.reservecontrol.core.error

import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

/** Відомості про невдалу спробу, які показує інтерфейс. */
data class RetryInfo(val attempt: Int, val maxAttempts: Int, val error: AppError, val delayMs: Long)

/**
 * Автоматичний повтор запиту при тимчасових помилках (таймаут, обрив, 408, 429, 5xx).
 * Затримка зростає експоненційно (1 → 2 → 4 с); для 429 і 503 враховується заголовок Retry-After.
 */
class RetryPolicy(
    val maxAttempts: Int = 3,
    private val baseDelayMs: Long = 1_000,
    private val maxDelayMs: Long = 8_000,
) {
    fun delayFor(attempt: Int, error: AppError): Long {
        val retryAfter = (error as? AppError.Http)?.retryAfterSec
        val wait = if (retryAfter != null) retryAfter * 1_000 else baseDelayMs shl (attempt - 1).coerceIn(0, 10)
        return wait.coerceAtMost(maxDelayMs)
    }

    suspend fun <T> execute(onRetry: (RetryInfo) -> Unit = {}, block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = ErrorHandler.classify(e)
                if (!error.retryable || attempt >= maxAttempts) throw AppException(error)
                val wait = delayFor(attempt, error)
                onRetry(RetryInfo(attempt, maxAttempts, error, wait))
                delay(wait)
                attempt++
            }
        }
    }
}
