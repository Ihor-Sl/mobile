package ua.kpi.tv32.reservecontrol.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.http.GET
import retrofit2.http.Query
import ua.kpi.tv32.reservecontrol.core.error.NoConnectionException

@Serializable
data class HourlyDto(
    val time: List<Long> = emptyList(),
    @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
    @SerialName("wind_speed_10m") val wind: List<Double?> = emptyList(),
)

@Serializable
data class WeatherDto(val hourly: HourlyDto? = null)

/** Відкритий сервіс прогнозу погоди Open-Meteo: ключ і реєстрація не потрібні. */
interface WeatherApi {
    @GET("forecast?hourly=temperature_2m,wind_speed_10m&wind_speed_unit=ms&timeformat=unixtime&timezone=auto&forecast_days=3")
    suspend fun forecast(@Query("latitude") latitude: Double, @Query("longitude") longitude: Double): WeatherDto
}

/** Не надсилає запит, якщо пристрій офлайн: користувач одразу бачить зрозумілу причину, а не таймаут. */
class ConnectivityInterceptor(private val isOnline: () -> Boolean) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!isOnline()) throw NoConnectionException()
        return chain.proceed(chain.request())
    }
}
