package ua.kpi.tv32.reservecontrol.core.error

import android.database.SQLException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import kotlin.coroutines.cancellation.CancellationException

/** Стандартне тіло помилки сервера. */
@Serializable
data class ErrorBody(
    @SerialName("error") val error: String? = null,
    @SerialName("message") val message: String? = null,
)

/** Немає підключення до мережі: запит навіть не надсилається. */
class NoConnectionException : IOException("немає підключення")

/** Єдине місце, де технічні винятки перетворюються на [AppError]. */
object ErrorHandler {
    private val json = Json { ignoreUnknownKeys = true }

    fun classify(t: Throwable): AppError = when (t) {
        is AppException -> t.error
        is NoConnectionException, is UnknownHostException -> AppError.NoInternet
        is InterruptedIOException -> AppError.Timeout // охоплює SocketTimeoutException і callTimeout OkHttp
        is HttpException -> {
            val body = runCatching { json.decodeFromString<ErrorBody>(t.response()?.errorBody()?.string().orEmpty()) }.getOrNull()
            val retryAfter = t.response()?.headers()?.get("Retry-After")?.toLongOrNull()
            AppError.Http(t.code(), body?.error, body?.message, retryAfter)
        }
        is SerializationException -> AppError.Parse(null)
        is IOException -> AppError.Network(t.message)
        is SQLException -> AppError.Storage(t.message)
        else -> AppError.Unknown(t.message)
    }
}

/** Виконує [block] і повертає Result; скасування корутини не перехоплюється. */
suspend fun <T> runSafely(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(AppException(ErrorHandler.classify(e)))
}

/** Класифікована помилка результату або null, якщо операція успішна. */
val Result<*>.appError: AppError?
    get() = exceptionOrNull()?.let(ErrorHandler::classify)
