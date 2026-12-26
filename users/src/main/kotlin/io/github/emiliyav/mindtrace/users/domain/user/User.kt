package io.github.emiliyav.mindtrace.users.domain.user

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class User(
    val id: UUID,
    val email: String,
    val createdAt: Instant,
    timeZone: ZoneId,
) {
    var timeZone: ZoneId = timeZone
        private set

    init {
        require(email.isNotBlank() && email.count { it == '@' } == 1 && email.substringBefore('@').isNotBlank() && email.substringAfter('@').isNotBlank())
        require(email.none { it.isWhitespace() })
    }

    fun changeTimeZone(zone: ZoneId) {
        timeZone = zone
    }
}
