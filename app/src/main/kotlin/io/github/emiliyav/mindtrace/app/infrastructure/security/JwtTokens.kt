package io.github.emiliyav.mindtrace.app.infrastructure.security

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.exceptions.JWTVerificationException
import io.github.emiliyav.mindtrace.users.application.port.AccessTokenIssuer
import io.github.emiliyav.mindtrace.users.application.port.IssuedToken
import java.time.Clock
import java.time.Duration
import java.util.Date
import java.util.UUID

class JwtTokens(
    secret: String,
    private val ttl: Duration = Duration.ofHours(12),
    private val clock: Clock = Clock.systemUTC(),
) : AccessTokenIssuer {
    private val issuer = "mind-trace"
    private val audience = "mind-trace-client"
    private val algorithm = Algorithm.HMAC256(secret.also { require(it.toByteArray(Charsets.UTF_8).size >= 32) })
    private val verifier = JWT.require(algorithm).withIssuer(issuer).withAudience(audience).build()

    init {
        require(!ttl.isNegative && !ttl.isZero)
    }

    override fun issue(userId: UUID): IssuedToken {
        val now = clock.instant()
        val expiresAt = now.plus(ttl)
        val token = JWT.create().withIssuer(issuer).withAudience(audience).withSubject(userId.toString())
            .withIssuedAt(Date.from(now)).withExpiresAt(Date.from(expiresAt)).sign(algorithm)
        return IssuedToken(token, expiresAt)
    }

    fun verify(token: String): UUID? = try {
        val decoded = verifier.verify(token)
        if (decoded.expiresAt == null || decoded.subject == null) null else UUID.fromString(decoded.subject)
    } catch (_: JWTVerificationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
