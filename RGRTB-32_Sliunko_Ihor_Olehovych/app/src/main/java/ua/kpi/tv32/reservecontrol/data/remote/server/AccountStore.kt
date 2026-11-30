package ua.kpi.tv32.reservecontrol.data.remote.server

import kotlinx.serialization.builtins.ListSerializer
import okio.ByteString.Companion.toByteString
import ua.kpi.tv32.reservecontrol.data.local.AccountEntity
import ua.kpi.tv32.reservecontrol.data.local.AuditEntity
import ua.kpi.tv32.reservecontrol.data.local.ServerDao
import ua.kpi.tv32.reservecontrol.data.remote.Http
import ua.kpi.tv32.reservecontrol.data.remote.SiteDto
import ua.kpi.tv32.reservecontrol.domain.model.Role
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Хешування паролів PBKDF2: сам пароль ніде не зберігається. */
object PasswordHasher {
    private const val ITERATIONS = 12_000
    private const val KEY_BITS = 256

    // Варіант із SHA-256 доступний лише з API 26, тому використано HMAC-SHA1
    private const val ALGORITHM = "PBKDF2WithHmacSHA1"

    fun newSalt(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.toByteString().hex()

    fun hash(password: String, salt: String): String {
        val spec = PBEKeySpec(password.toCharArray(), salt.toByteArray(), ITERATIONS, KEY_BITS)
        return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded.toByteString().hex()
    }
}

/** Реєстр об'єктів на боці сервера: переживає перезапуск застосунку. */
interface SiteStore {
    fun load(): List<SiteDto>?
    fun save(sites: List<SiteDto>)
}

class FileSiteStore(private val file: File) : SiteStore {
    override fun load(): List<SiteDto>? =
        if (file.exists()) runCatching { Http.json.decodeFromString(ListSerializer(SiteDto.serializer()), file.readText()) }.getOrNull() else null

    override fun save(sites: List<SiteDto>) = file.writeText(Http.json.encodeToString(ListSerializer(SiteDto.serializer()), sites))
}

class MemorySiteStore(private var sites: List<SiteDto>? = null) : SiteStore {
    override fun load() = sites
    override fun save(sites: List<SiteDto>) {
        this.sites = sites
    }
}

/** Сховище облікових записів і журналу дій на боці сервера. */
interface AccountStore {
    fun find(username: String): AccountEntity?
    fun all(): List<AccountEntity>
    fun insert(account: AccountEntity): Boolean
    fun setRole(username: String, role: Role): Boolean
    fun record(entry: AuditEntity)
    fun audit(limit: Int): List<AuditEntity>
}

class RoomAccountStore(private val dao: ServerDao) : AccountStore {
    override fun find(username: String) = dao.account(username)
    override fun all() = dao.accounts()
    override fun insert(account: AccountEntity) = dao.insertAccount(account) != -1L
    override fun setRole(username: String, role: Role) = dao.updateRole(username, role) > 0
    override fun record(entry: AuditEntity) = dao.insertAudit(entry)
    override fun audit(limit: Int) = dao.audit(limit)
}

class MemoryAccountStore : AccountStore {
    private val accounts = LinkedHashMap<String, AccountEntity>()
    private val log = ArrayList<AuditEntity>()

    override fun find(username: String) = synchronized(this) { accounts[username] }
    override fun all() = synchronized(this) { accounts.values.toList() }
    override fun insert(account: AccountEntity) = synchronized(this) {
        if (account.username in accounts) false else {
            accounts[account.username] = account
            true
        }
    }
    override fun setRole(username: String, role: Role) = synchronized(this) {
        accounts[username]?.let { accounts[username] = it.copy(role = role) } != null
    }
    override fun record(entry: AuditEntity) { synchronized(this) { log += entry } }
    override fun audit(limit: Int) = synchronized(this) { log.reversed().take(limit) }
}
