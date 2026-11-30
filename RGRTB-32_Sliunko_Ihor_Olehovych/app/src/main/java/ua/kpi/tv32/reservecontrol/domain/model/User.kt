package ua.kpi.tv32.reservecontrol.domain.model

/** Ролі користувачів: від них залежать доступні дії. */
enum class Role(val label: String, val canOperate: Boolean, val canAdminister: Boolean) {
    ADMIN("Головний енергетик", true, true),
    OPERATOR("Черговий диспетчер", true, false),
    VIEWER("Інспектор", false, false),
}

/** Користувач поточної сесії. */
data class Session(
    val username: String,
    val name: String,
    val role: Role,
    val token: String,
    val expiresAtMs: Long,
)

data class UserAccount(val username: String, val name: String, val email: String, val role: Role, val createdAt: Long)

data class AuditRecord(val timeMs: Long, val user: String, val action: String, val success: Boolean)
