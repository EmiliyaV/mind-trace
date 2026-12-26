package io.github.emiliyav.mindtrace.app.application.users

import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.users.application.port.AccessTokenIssuer
import io.github.emiliyav.mindtrace.users.application.port.CredentialRepository
import io.github.emiliyav.mindtrace.users.application.port.IssuedToken
import io.github.emiliyav.mindtrace.users.application.port.PasswordHasher
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import io.github.emiliyav.mindtrace.users.domain.user.User
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

data class LoginResult(val user: User, val token: IssuedToken)

class UserUseCases(
    private val users: UserRepository,
    private val credentials: CredentialRepository,
    private val tx: TransactionRunner,
    private val passwords: PasswordHasher,
    private val tokens: AccessTokenIssuer,
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun register(email: String, password: String, timeZone: ZoneId): User {
        val normalized = email.trim().lowercase(Locale.ROOT)
        if (password.length !in 12..256) throw InvalidRequest("Password must contain 12 to 256 characters")
        val user = User(UUID.randomUUID(), normalized, clock.instant(), timeZone)
        val hash = passwords.hash(password)
        require(hash.isNotBlank())
        try {
            return tx.execute {
                if (users.findByEmail(normalized) != null) throw Conflict("Account already exists")
                users.insert(user)
                credentials.insert(user.id, hash)
                user
            }
        } catch (_: DuplicateRecord) {
            throw Conflict("Account already exists")
        }
    }

    suspend fun login(email: String, password: String): LoginResult {
        if (password.isEmpty() || password.length > 256) throw Unauthorized("Invalid credentials")
        val identity = tx.execute {
            users.findByEmail(email.trim().lowercase(Locale.ROOT))?.let {
                it to credentials.findPasswordHash(it.id)
            }
        }
        val verified = passwords.verify(password, identity?.second)
        if (!verified || identity == null || identity.second == null) throw Unauthorized("Invalid credentials")
        val user = identity.first
        return LoginResult(user, tokens.issue(user.id))
    }

    suspend fun get(userId: UUID): User = tx.execute {
        users.findById(userId) ?: throw NotFound("User not found")
    }

    suspend fun changeTimeZone(userId: UUID, zone: ZoneId): User = tx.execute {
        val user = users.lockById(userId) ?: throw NotFound("User not found")
        user.changeTimeZone(zone)
        users.save(user)
        user
    }
}
