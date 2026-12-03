package io.github.emiliyav.mindtrace.users.application.port

import io.github.emiliyav.mindtrace.users.domain.user.User
import java.util.UUID

interface UserRepository {
    fun findById(id: UUID): User?
    fun lockById(id: UUID): User?
    fun findByEmail(email: String): User?
    fun findAll(offset: Int, limit: Int): List<User>
    fun existsById(id: UUID): Boolean = findById(id) != null
    fun insert(user: User)
    fun save(user: User)
    fun deleteById(id: UUID): Boolean
}
