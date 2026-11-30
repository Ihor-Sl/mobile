package ua.kpi.tv32.reservecontrol.unit

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.core.error.ErrorHandler
import ua.kpi.tv32.reservecontrol.core.error.NoConnectionException
import ua.kpi.tv32.reservecontrol.core.error.RetryInfo
import ua.kpi.tv32.reservecontrol.core.error.RetryPolicy
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.data.remote.Jwt
import ua.kpi.tv32.reservecontrol.data.remote.JwtClaims
import ua.kpi.tv32.reservecontrol.data.remote.server.PasswordHasher
import ua.kpi.tv32.reservecontrol.domain.model.Role
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkRulesTest {

    private fun http(code: Int, body: String = "", retryAfter: String? = null): HttpException {
        val raw = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://x.example/").build())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("m")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .build()
        return HttpException(Response.error<Any>(body.toResponseBody("application/json".toMediaType()), raw))
    }

    @Test
    fun `technical exceptions become understandable errors`() {
        assertEquals(AppError.NoInternet, ErrorHandler.classify(NoConnectionException()))
        assertEquals(AppError.NoInternet, ErrorHandler.classify(UnknownHostException()))
        assertEquals(AppError.Timeout, ErrorHandler.classify(SocketTimeoutException()))
        assertTrue(ErrorHandler.classify(IOException("reset")) is AppError.Network)
        assertTrue(ErrorHandler.classify(IllegalStateException("x")) is AppError.Unknown)
    }

    @Test
    fun `server message and code are read from body`() {
        val e = ErrorHandler.classify(http(409, """{"error":"username_taken","message":"Логін зайнято"}""")) as AppError.Http
        assertEquals("username_taken", e.reason)
        assertEquals("Логін зайнято", e.message)
        val empty = ErrorHandler.classify(http(403)) as AppError.Http
        assertEquals("Недостатньо прав для цієї операції", empty.message)
        assertNull(empty.reason)
    }

    @Test
    fun `temporary errors are retried with growing delay`() = runTest {
        // Arrange
        val retries = mutableListOf<RetryInfo>()
        var calls = 0
        // Act
        val result = RetryPolicy(maxAttempts = 3).execute({ retries += it }) {
            if (++calls < 3) throw http(503) else "ok"
        }
        // Assert
        assertEquals("ok", result)
        assertEquals(listOf(1_000L, 2_000L), retries.map { it.delayMs })
        assertEquals(3_000L, currentTime)
    }

    @Test
    fun `retry after header has priority`() = runTest {
        var calls = 0
        RetryPolicy().execute { if (++calls < 2) throw http(429, retryAfter = "5") else Unit }
        assertEquals(5_000L, currentTime)
    }

    @Test
    fun `permanent errors are not retried`() = runTest {
        var calls = 0
        try {
            RetryPolicy().execute { calls++; throw http(404) }
            fail("очікувалась помилка")
        } catch (e: AppException) {
            assertEquals(404, (e.error as AppError.Http).code)
        }
        assertEquals(1, calls)
    }

    @Test
    fun `retry stops after the last attempt`() = runTest {
        var calls = 0
        val result = runSafely { RetryPolicy(maxAttempts = 3).execute { calls++; throw SocketTimeoutException() } }
        assertEquals(AppError.Timeout, result.appError)
        assertEquals(3, calls)
    }

    private val claims = JwtClaims("admin", "Адмін", Role.ADMIN.name, 1_000, 2_000)

    @Test
    fun `token round trip and expiry`() {
        val token = Jwt.encode(claims, "secret")
        assertEquals(claims, Jwt.decode(token))
        assertEquals(Jwt.Verification.Valid(claims), Jwt.verify(token, "secret", 1_500))
        assertEquals(Jwt.Verification.Expired, Jwt.verify(token, "secret", 2_000))
    }

    @Test
    fun `forged token is rejected`() {
        val token = Jwt.encode(claims.copy(role = Role.VIEWER.name), "secret")
        val forged = Jwt.encode(claims, "other").split('.')
        val mixed = "${forged[0]}.${forged[1]}.${token.substringAfterLast('.')}"
        assertEquals(Jwt.Verification.Invalid, Jwt.verify(mixed, "secret", 1_500))
        assertEquals(Jwt.Verification.Invalid, Jwt.verify("abc", "secret", 1_500))
        assertNull(Jwt.decode("a.b.c"))
    }

    @Test
    fun `password hash depends on salt`() {
        val salt = PasswordHasher.newSalt()
        assertEquals(PasswordHasher.hash("Admin2026", salt), PasswordHasher.hash("Admin2026", salt))
        assertTrue(PasswordHasher.hash("Admin2026", salt) != PasswordHasher.hash("Admin2026", PasswordHasher.newSalt()))
        assertEquals(64, PasswordHasher.hash("x", salt).length)
    }
}
