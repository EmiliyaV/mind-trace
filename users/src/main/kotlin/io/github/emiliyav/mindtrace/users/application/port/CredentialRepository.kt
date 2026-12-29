package io.github.emiliyav.mindtrace.users.application.port

import java.util.UUID

interface CredentialRepository {
    fun findPasswordHash(userId: UUID): String?
    fun insert(userId: UUID, passwordHash: String)
    fun save(userId: UUID, passwordHash: String)
    fun deleteByUserId(userId: UUID): Boolean
}
