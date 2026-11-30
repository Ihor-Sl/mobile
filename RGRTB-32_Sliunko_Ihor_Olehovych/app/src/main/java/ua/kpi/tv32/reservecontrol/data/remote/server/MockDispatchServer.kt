package ua.kpi.tv32.reservecontrol.data.remote.server

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import ua.kpi.tv32.reservecontrol.core.error.NoConnectionException
import ua.kpi.tv32.reservecontrol.core.text.enumOr
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.MINUTE_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.data.local.AccountEntity
import ua.kpi.tv32.reservecontrol.data.local.AuditEntity
import ua.kpi.tv32.reservecontrol.data.remote.AtsTestRequest
import ua.kpi.tv32.reservecontrol.data.remote.AuditDto
import ua.kpi.tv32.reservecontrol.data.remote.DtoMappers
import ua.kpi.tv32.reservecontrol.data.remote.Http
import ua.kpi.tv32.reservecontrol.data.remote.Jwt
import ua.kpi.tv32.reservecontrol.data.remote.JwtClaims
import ua.kpi.tv32.reservecontrol.data.remote.LoginRequest
import ua.kpi.tv32.reservecontrol.data.remote.LoginResponse
import ua.kpi.tv32.reservecontrol.data.remote.QueueDto
import ua.kpi.tv32.reservecontrol.data.remote.RegisterRequest
import ua.kpi.tv32.reservecontrol.data.remote.RoleRequest
import ua.kpi.tv32.reservecontrol.data.remote.ScadaEventDto
import ua.kpi.tv32.reservecontrol.data.remote.ScheduleDto
import ua.kpi.tv32.reservecontrol.data.remote.SiteDto
import ua.kpi.tv32.reservecontrol.data.remote.UserDto
import ua.kpi.tv32.reservecontrol.data.remote.WindowDto
import ua.kpi.tv32.reservecontrol.data.sample.SampleData
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario
import ua.kpi.tv32.reservecontrol.domain.model.Role
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Імітаційний диспетчерський сервер: останній перехоплювач OkHttp, який формує відповідь замість мережі.
 * Retrofit, серіалізація, авторизація й обробка HTTP-кодів працюють так само, як зі справжнім бекендом.
 * [fault] дозволяє відтворити збої мережі й сервера.
 */
class MockDispatchServer(
    private val accounts: AccountStore,
    private val siteStore: SiteStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val latencyMs: Long = 350,
    private val slowMs: Long = 3_000,
) : Interceptor {

    @Volatile
    var fault: FaultScenario = FaultScenario.NORMAL
        set(value) {
            field = value
            counter.set(0)
        }

    private val counter = AtomicInteger()
    private val failedLogins = ConcurrentHashMap<String, Int>()
    private val lockedUntil = ConcurrentHashMap<String, Long>()
    private val sites: ConcurrentHashMap<String, SiteDto> by lazy {
        val stored = siteStore.load() ?: SampleData.serverSites(now()).map(DtoMappers::dto)
        ConcurrentHashMap(stored.mapNotNull { s -> s.id?.let { it to s } }.toMap())
    }

    private class HttpError(
        val code: Int,
        val error: String,
        override val message: String,
        val headers: Map<String, String> = emptyMap(),
    ) : Exception(message)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        sleep(latencyMs)
        return try {
            faultResponse(request) ?: route(request)
        } catch (e: HttpError) {
            Http.error(request, e.code, e.error, e.message, e.headers)
        } catch (e: SerializationException) {
            Http.error(request, 400, "bad_request", "Некоректне тіло запиту")
        }
    }

    private fun faultResponse(request: Request): Response? {
        val n = counter.incrementAndGet()
        when (fault) {
            FaultScenario.NORMAL -> Unit
            FaultScenario.SLOW -> sleep(slowMs)
            FaultScenario.TRANSIENT_503 -> if (n % 3 != 0) throw HttpError(503, "unavailable", "Сервер перезапускається")
            FaultScenario.RATE_LIMIT_429 -> if (n % 2 == 1) throw HttpError(
                429,
                "rate_limited",
                "Перевищено ліміт запитів",
                mapOf("Retry-After" to "2"),
            )
            FaultScenario.SERVER_500 -> throw HttpError(500, "internal", "Внутрішня помилка сервера")
            FaultScenario.BAD_JSON -> return Http.respond(request, 200, "{\"items\": \"не масив\"")
            FaultScenario.OFFLINE -> throw NoConnectionException()
            FaultScenario.EXPIRED_401 -> if (!request.url.encodedPath.contains("/auth/")) throw HttpError(
                401,
                "token_expired",
                "Термін дії сесії минув",
            )
        }
        return null
    }

    private fun route(request: Request): Response {
        val path = request.url.pathSegments.dropWhile { it != "api" }.drop(1).filter { it.isNotEmpty() }
        val all = Role.entries.toSet()
        val operators = setOf(Role.OPERATOR, Role.ADMIN)
        val admins = setOf(Role.ADMIN)
        return when {
            request.matches("POST", path, "auth", "login") -> login(request)
            request.matches("POST", path, "auth", "register") -> register(request)
            request.matches("GET", path, "facilities") -> authorized(request, all, "Перегляд об'єктів") {
                ok(request, ListSerializer(SiteDto.serializer()), sites.values.sortedBy { it.id })
            }
            request.matches("PUT", path, "facilities", "*") -> authorized(request, operators, "Зміна об'єкта ${path[1]}", log = true) {
                val dto = read(request, SiteDto.serializer())
                if (DtoMappers.site(dto) == null) throw HttpError(400, "validation", "Обов'язкові поля об'єкта не заповнено")
                sites[path[1]] = dto
                siteStore.save(sites.values.toList())
                ok(request, SiteDto.serializer(), dto)
            }
            request.matches("DELETE", path, "facilities", "*") -> authorized(
                request,
                operators,
                "Видалення об'єкта ${path[1]}",
                log = true,
            ) {
                sites.remove(path[1])
                siteStore.save(sites.values.toList())
                Http.respond(request, 200, "{}")
            }
            request.matches("GET", path, "outages", "schedule") -> authorized(request, all, "Графік відключень") {
                val date = request.url.queryParameter("date") ?: throw HttpError(400, "bad_request", "Параметр date обов'язковий")
                val queues = SampleData.schedule(date).map { q -> QueueDto(q.queue, q.windows.map { WindowDto(it.fromH, it.toH) }) }
                ok(request, ScheduleDto.serializer(), ScheduleDto(date, queues))
            }
            request.matches("GET", path, "events") -> authorized(request, all, "Події SCADA") {
                ok(request, ListSerializer(ScadaEventDto.serializer()), scadaEvents())
            }
            request.matches("POST", path, "ats", "test") -> authorized(request, operators, "Випробування АВР") { claims ->
                val body = read(request, AtsTestRequest.serializer())
                record(claims.subject, "Випробування АВР ${body.facilityId}", body.success)
                ok(request, AuditDto.serializer(), AuditDto(now(), claims.subject, "Випробування АВР ${body.facilityId}", body.success))
            }
            request.matches("GET", path, "admin", "audit") -> authorized(request, admins, "Журнал дій") {
                ok(
                    request,
                    ListSerializer(AuditDto.serializer()),
                    accounts.audit(50).map { AuditDto(it.timeMs, it.user, it.action, it.success) },
                )
            }
            request.matches("GET", path, "admin", "users") -> authorized(request, admins, "Список користувачів") {
                ok(request, ListSerializer(UserDto.serializer()), accounts.all().map(::userDto))
            }
            request.matches("PUT", path, "admin", "users", "*") -> authorized(
                request,
                admins,
                "Зміна ролі ${path[2]}",
                log = true,
            ) { claims ->
                if (path[2] == claims.subject) throw HttpError(409, "self_role", "Власну роль змінити не можна")
                val role = Role.entries.firstOrNull { it.name == read(request, RoleRequest.serializer()).role } ?: throw HttpError(
                    400,
                    "bad_role",
                    "Невідома роль",
                )
                if (!accounts.setRole(path[2], role)) throw HttpError(404, "not_found", "Користувача не знайдено")
                ok(request, UserDto.serializer(), userDto(accounts.find(path[2])!!))
            }
            else -> throw HttpError(404, "not_found", "Ресурс не знайдено")
        }
    }

    private fun login(request: Request): Response {
        ensureAccounts()
        val body = read(request, LoginRequest.serializer())
        val username = body.username.trim().lowercase()
        val time = now()
        lockedUntil[username]?.takeIf { time < it }?.let { until ->
            val wait = (until - time + 999) / 1000
            throw HttpError(423, "locked", "Забагато невдалих спроб. Зачекайте $wait с")
        }
        val account = accounts.find(username)
        if (account == null || PasswordHasher.hash(body.password, account.salt) != account.passwordHash) {
            val fails = failedLogins.merge(username, 1, Int::plus) ?: 1
            if (fails >= MAX_FAILED) {
                lockedUntil[username] = time + LOCK_MS
                failedLogins.remove(username)
            }
            record(username, "Вхід: невірний пароль", false)
            throw HttpError(401, "invalid_credentials", "Невірний логін або пароль")
        }
        failedLogins.remove(username)
        record(username, "Вхід", true)
        return token(request, account, 200)
    }

    private fun register(request: Request): Response {
        ensureAccounts()
        val body = read(request, RegisterRequest.serializer())
        val username = body.username.trim().lowercase()
        val salt = PasswordHasher.newSalt()
        val account = AccountEntity(
            username,
            body.name.trim(),
            body.email.trim(),
            Role.VIEWER,
            PasswordHasher.hash(body.password, salt),
            salt,
            now(),
        )
        if (!accounts.insert(account)) throw HttpError(409, "username_taken", "Логін «$username» уже зайнято")
        record(username, "Реєстрація", true)
        return token(request, account, 201)
    }

    private fun token(request: Request, account: AccountEntity, code: Int): Response {
        val issued = now() / 1000
        val claims = JwtClaims(account.username, account.name, account.role.name, issued, issued + TOKEN_TTL_SEC)
        val body = LoginResponse(Jwt.encode(claims, SECRET), TOKEN_TTL_SEC)
        return Http.respond(request, code, Http.json.encodeToString(LoginResponse.serializer(), body))
    }

    /** Перевірка токена й ролі: 401 — сесія недійсна, 403 — прав недостатньо. */
    private fun authorized(
        request: Request,
        allowed: Set<Role>,
        action: String,
        log: Boolean = false,
        handler: (JwtClaims) -> Response,
    ): Response {
        val header = request.header("Authorization") ?: throw HttpError(401, "token_missing", "Потрібна автентифікація")
        val claims = when (val v = Jwt.verify(header.removePrefix("Bearer ").trim(), SECRET, now() / 1000)) {
            is Jwt.Verification.Valid -> v.claims
            Jwt.Verification.Expired -> throw HttpError(401, "token_expired", "Термін дії сесії минув")
            Jwt.Verification.Invalid -> throw HttpError(401, "token_invalid", "Токен недійсний")
        }
        if (claims.roleOrNull !in allowed) {
            record(claims.subject, "$action: немає прав", false)
            throw HttpError(403, "forbidden", "Недостатньо прав для дії «$action»")
        }
        val response = handler(claims)
        if (log) record(claims.subject, action, true)
        return response
    }

    /** Демонстраційні облікові записи створюються під час першого звернення до сервера. */
    private fun ensureAccounts() {
        if (accounts.all().isNotEmpty()) return
        DEMO_ACCOUNTS.forEachIndexed { i, (username, password, name, role) ->
            val salt = PasswordHasher.newSalt()
            accounts.insert(
                AccountEntity(
                    username,
                    name,
                    "$username@reserve.example",
                    enumOr(role, Role.VIEWER),
                    PasswordHasher.hash(password, salt),
                    salt,
                    now() - (10 - i) * DAY_MS,
                )
            )
        }
    }

    /** Події SCADA за останню добу; ідентифікатори прив'язані до дати, тому повторний імпорт не створює дублів. */
    private fun scadaEvents(): List<ScadaEventDto> {
        val day = TimeText.startOfDay(now() - DAY_MS)
        val stamp = TimeText.isoDate(day)
        return listOf(
            ScadaEventDto(
                "SCADA-$stamp-1",
                "F-01",
                day + 3 * HOUR_MS,
                45,
                "GENSET",
                "GRID_FAILURE",
                112.0,
                24.9,
                "OK",
                "Відключення фідера 10 кВ",
            ),
            ScadaEventDto(
                "SCADA-$stamp-2",
                "F-06",
                day + 5 * HOUR_MS + 20 * MINUTE_MS,
                6,
                "UPS",
                "GRID_FAILURE",
                48.0,
                0.0,
                "OK",
                "Короткочасний провал напруги",
            ),
            ScadaEventDto(
                "SCADA-$stamp-3",
                "F-09",
                day + 11 * HOUR_MS,
                90,
                "GENSET",
                "SCHEDULE",
                104.0,
                48.6,
                "DELAYED",
                "Пуск ДГУ з другої спроби",
            ),
            ScadaEventDto("SCADA-$stamp-4", "F-12", day + 2 * HOUR_MS, -5, "UPS", "GRID_FAILURE", 20.0, 0.0, "OK", "Пошкоджений запис"),
        )
    }

    private fun record(user: String, action: String, success: Boolean) = accounts.record(
        AuditEntity(timeMs = now(), user = user, action = action, success = success)
    )

    private fun userDto(a: AccountEntity) = UserDto(a.username, a.name, a.email, a.role.name, a.createdAt)

    private fun <T> read(request: Request, serializer: KSerializer<T>): T = Http.json.decodeFromString(serializer, Http.bodyOf(request))

    private fun <T> ok(request: Request, serializer: KSerializer<T>, body: T) = Http.respond(
        request,
        200,
        Http.json.encodeToString(serializer, body),
    )

    private fun Request.matches(method: String, path: List<String>, vararg pattern: String): Boolean =
        this.method == method && path.size == pattern.size && path.zip(pattern).all { (a, b) -> b == "*" || a == b }

    /** Затримка виконується в потоці OkHttp, а не в головному. */
    private fun sleep(ms: Long) {
        if (ms > 0) Thread.sleep(ms)
    }

    companion object {
        private const val SECRET = "reserve-control-dispatch-secret"
        private const val TOKEN_TTL_SEC = 12 * 3600L
        private const val MAX_FAILED = 3
        private const val LOCK_MS = 30_000L

        data class DemoAccount(val username: String, val password: String, val name: String, val role: String)

        val DEMO_ACCOUNTS = listOf(
            DemoAccount("admin", "Admin2026", "Ігор Слюнько", "ADMIN"),
            DemoAccount("operator", "Oper2026", "Олена Коваль", "OPERATOR"),
            DemoAccount("viewer", "View2026", "Петро Мельник", "VIEWER"),
        )
    }
}
