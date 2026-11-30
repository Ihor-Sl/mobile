package ua.kpi.tv32.reservecontrol.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import ua.kpi.tv32.reservecontrol.domain.model.Role

/** Корисне навантаження JWT; часи — у секундах Unix (RFC 7519). */
@Serializable
data class JwtClaims(
    @SerialName("sub") val subject: String,
    val name: String,
    val role: String,
    @SerialName("iat") val issuedAt: Long,
    @SerialName("exp") val expiresAt: Long,
) {
    val roleOrNull: Role? get() = Role.entries.firstOrNull { it.name == role }
    fun isExpired(nowSec: Long) = nowSec >= expiresAt
}

/**
 * JWT із підписом HS256. Клієнт лише читає роль і термін дії ([decode]);
 * підпис перевіряє сервер ([verify]), тому підмінена роль буде відхилена.
 */
object Jwt {
    private const val HEADER = """{"alg":"HS256","typ":"JWT"}"""

    sealed interface Verification {
        data class Valid(val claims: JwtClaims) : Verification
        data object Invalid : Verification
        data object Expired : Verification
    }

    fun encode(claims: JwtClaims, secret: String): String {
        val content = "${HEADER.encodeUtf8().url()}.${Http.json.encodeToString(JwtClaims.serializer(), claims).encodeUtf8().url()}"
        return "$content.${sign(content, secret)}"
    }

    fun decode(token: String): JwtClaims? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val payload = parts[1].decodeBase64()?.utf8() ?: return null
        return try {
            Http.json.decodeFromString(JwtClaims.serializer(), payload)
        } catch (e: SerializationException) {
            null
        }
    }

    fun verify(token: String, secret: String, nowSec: Long): Verification {
        val claims = decode(token) ?: return Verification.Invalid
        if (sign(token.substringBeforeLast('.'), secret) != token.substringAfterLast('.')) return Verification.Invalid
        return if (claims.isExpired(nowSec)) Verification.Expired else Verification.Valid(claims)
    }

    private fun sign(content: String, secret: String) = content.encodeUtf8().hmacSha256(secret.encodeUtf8()).url()

    private fun ByteString.url() = base64Url().trimEnd('=')
}
