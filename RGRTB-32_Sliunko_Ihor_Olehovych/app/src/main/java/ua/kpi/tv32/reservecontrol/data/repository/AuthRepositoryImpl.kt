package ua.kpi.tv32.reservecontrol.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.HttpException
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.data.prefs.TokenStorage
import ua.kpi.tv32.reservecontrol.data.remote.AtsTestRequest
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.DtoMappers
import ua.kpi.tv32.reservecontrol.data.remote.Jwt
import ua.kpi.tv32.reservecontrol.data.remote.LoginRequest
import ua.kpi.tv32.reservecontrol.data.remote.LoginResponse
import ua.kpi.tv32.reservecontrol.data.remote.RegisterRequest
import ua.kpi.tv32.reservecontrol.data.remote.RoleRequest
import ua.kpi.tv32.reservecontrol.domain.model.AuditRecord
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.Session
import ua.kpi.tv32.reservecontrol.domain.model.UserAccount
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository

/**
 * Сесія користувача: токен зберігається в DataStore, поточна сесія — у StateFlow.
 * Прострочений токен видаляється під час відновлення, тому застосунок повертається на екран входу.
 */
class AuthRepositoryImpl(
    private val api: DispatchApi,
    private val storage: TokenStorage,
    private val now: () -> Long = System::currentTimeMillis,
) : AuthRepository {
    private val state = MutableStateFlow<Session?>(null)
    override val session: StateFlow<Session?> = state.asStateFlow()

    override suspend fun restore(): Session? {
        val session = storage.read()?.let(::parse)
        if (session == null || session.expiresAtMs <= now()) {
            logout()
            return null
        }
        state.value = session
        return session
    }

    override suspend fun login(username: String, password: String): Session =
        open(api.login(LoginRequest(username.trim().lowercase(), password)))

    override suspend fun register(username: String, name: String, email: String, password: String): Session =
        open(api.register(RegisterRequest(username.trim().lowercase(), name.trim(), email.trim(), password)))

    override suspend fun logout() {
        state.value = null
        storage.save(null)
    }

    override suspend fun reportAtsTest(facilityId: String, success: Boolean, durationSec: Double) {
        guarded { api.reportAtsTest(AtsTestRequest(facilityId, success, durationSec)) }
    }

    override suspend fun audit(): List<AuditRecord> = guarded {
        api.audit().map { AuditRecord(it.time ?: 0, it.user.orEmpty(), it.action.orEmpty(), it.success ?: false) }
    }

    override suspend fun users(): List<UserAccount> = guarded { api.users().mapNotNull(DtoMappers::user) }

    override suspend fun setRole(username: String, role: Role) {
        guarded { api.setRole(username, RoleRequest(role.name)) }
    }

    private suspend fun open(response: LoginResponse): Session {
        val session = response.accessToken?.let(::parse) ?: throw AppException(AppError.Parse("токен"))
        storage.save(session.token)
        state.value = session
        return session
    }

    private fun parse(token: String): Session? {
        val claims = Jwt.decode(token) ?: return null
        val role = claims.roleOrNull ?: return null
        return Session(claims.subject, claims.name, role, token, claims.expiresAt * 1000)
    }

    /** 401 від захищеного ресурсу означає, що сесія завершилась. */
    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        if (e.code() == 401) logout()
        throw e
    }
}
