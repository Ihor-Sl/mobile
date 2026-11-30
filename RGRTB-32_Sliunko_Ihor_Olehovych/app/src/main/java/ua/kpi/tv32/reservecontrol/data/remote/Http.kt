package ua.kpi.tv32.reservecontrol.data.remote

import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import ua.kpi.tv32.reservecontrol.core.error.ErrorBody
import java.util.concurrent.TimeUnit

object Http {
    const val DISPATCH_URL = "https://dispatch.reserve-control.example/api/"
    const val WEATHER_URL = "https://api.open-meteo.com/v1/"
    private const val TIMEOUT_SEC = 8L
    private val MEDIA = "application/json; charset=utf-8".toMediaType()

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** Перехоплювачі виконуються в указаному порядку; для імітаційного сервера він останній у ланцюжку. */
    fun retrofit(baseUrl: String, vararg interceptors: Interceptor): Retrofit {
        val client = OkHttpClient.Builder()
            .apply { interceptors.forEach { addInterceptor(it) } }
            .callTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory(MEDIA))
            .build()
    }

    fun respond(request: Request, code: Int, body: String, headers: Map<String, String> = emptyMap()): Response =
        Response.Builder()
            .request(request)
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody(MEDIA))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()

    fun error(request: Request, code: Int, error: String, message: String, headers: Map<String, String> = emptyMap()): Response =
        respond(request, code, json.encodeToString(ErrorBody.serializer(), ErrorBody(error, message)), headers)

    fun bodyOf(request: Request): String = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
}

/** Додає «Authorization: Bearer …» до кожного запиту, крім позначених службовим заголовком «No-Auth». */
class AuthInterceptor(private val token: () -> String?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(NO_AUTH) != null) return chain.proceed(request.newBuilder().removeHeader(NO_AUTH).build())
        val value = token() ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $value").build())
    }

    private companion object {
        const val NO_AUTH = "No-Auth"
    }
}
