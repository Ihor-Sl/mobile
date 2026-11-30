package ua.kpi.tv32.reservecontrol.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class RegisterRequest(val username: String, val name: String, val email: String, val password: String)

@Serializable
data class LoginResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
)

@Serializable
data class UnitDto(
    val kind: String? = null,
    val inventory: String? = null,
    @SerialName("rated_kw") val ratedKw: Double? = null,
    @SerialName("tank_l") val tankL: Double? = null,
    @SerialName("fuel_l") val fuelL: Double? = null,
    @SerialName("full_load_lph") val fullLoadLph: Double? = null,
    @SerialName("battery_kwh") val batteryKwh: Double? = null,
    @SerialName("soc_percent") val socPercent: Double? = null,
    @SerialName("efficiency_percent") val efficiencyPercent: Double? = null,
    @SerialName("engineer_email") val engineerEmail: String? = null,
    @SerialName("serviced_at") val servicedAt: Long? = null,
)

/** Об'єкт у відповіді сервера; поля можуть бути відсутніми, тому перевіряються під час перетворення. */
@Serializable
data class SiteDto(
    val id: String? = null,
    val name: String? = null,
    val type: String? = null,
    val category: String? = null,
    val status: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val address: String? = null,
    val description: String? = null,
    @SerialName("total_load_kw") val totalLoadKw: Double? = null,
    @SerialName("critical_load_kw") val criticalLoadKw: Double? = null,
    val queue: String? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
    val units: List<UnitDto>? = null,
)

@Serializable
data class WindowDto(@SerialName("from_h") val fromH: Int? = null, @SerialName("to_h") val toH: Int? = null)

@Serializable
data class QueueDto(val queue: String? = null, val windows: List<WindowDto>? = null)

@Serializable
data class ScheduleDto(val date: String? = null, val queues: List<QueueDto>? = null)

@Serializable
data class ScadaEventDto(
    @SerialName("remote_id") val remoteId: String? = null,
    @SerialName("facility_id") val facilityId: String? = null,
    @SerialName("started_at") val startedAt: Long? = null,
    @SerialName("duration_min") val durationMin: Int? = null,
    val source: String? = null,
    val cause: String? = null,
    @SerialName("load_kw") val loadKw: Double? = null,
    @SerialName("fuel_l") val fuelL: Double? = null,
    val status: String? = null,
    val note: String? = null,
)

@Serializable
data class AtsTestRequest(
    @SerialName("facility_id") val facilityId: String,
    val success: Boolean,
    @SerialName("duration_sec") val durationSec: Double,
)

@Serializable
data class AuditDto(val time: Long? = null, val user: String? = null, val action: String? = null, val success: Boolean? = null)

@Serializable
data class UserDto(
    val username: String? = null,
    val name: String? = null,
    val email: String? = null,
    val role: String? = null,
    @SerialName("created_at") val createdAt: Long? = null,
)

@Serializable
data class RoleRequest(val role: String)

/** REST API диспетчерського центру. Токен додає AuthInterceptor; «No-Auth» вимикає його для входу й реєстрації. */
interface DispatchApi {
    @Headers("No-Auth: true")
    @POST("auth/login")
    suspend fun login(@Body body: LoginRequest): LoginResponse

    @Headers("No-Auth: true")
    @POST("auth/register")
    suspend fun register(@Body body: RegisterRequest): LoginResponse

    @GET("facilities")
    suspend fun facilities(): List<SiteDto>

    @PUT("facilities/{id}")
    suspend fun saveFacility(@Path("id") id: String, @Body body: SiteDto): SiteDto

    @DELETE("facilities/{id}")
    suspend fun deleteFacility(@Path("id") id: String)

    @GET("outages/schedule")
    suspend fun schedule(@Query("date") date: String): ScheduleDto

    @GET("events")
    suspend fun events(): List<ScadaEventDto>

    @POST("ats/test")
    suspend fun reportAtsTest(@Body body: AtsTestRequest): AuditDto

    @GET("admin/audit")
    suspend fun audit(): List<AuditDto>

    @GET("admin/users")
    suspend fun users(): List<UserDto>

    @PUT("admin/users/{username}")
    suspend fun setRole(@Path("username") username: String, @Body body: RoleRequest): UserDto
}
