package io.github.emiliyav.mindtrace.users.application.port

import java.time.Instant
import java.util.UUID

interface PasswordHasher {
    suspend fun hash(password: String): String
    suspend fun verify(password: String, storedHash: String?): Boolean
}

data class IssuedToken(val value: String, val expiresAt: Instant) {
    init {
        require(value.isNotBlank())
    }

    override fun toString(): String = "IssuedToken(expiresAt=$expiresAt)"
}

fun interface AccessTokenIssuer {
    fun issue(userId: UUID): IssuedToken
}
