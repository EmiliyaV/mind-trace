package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import io.github.emiliyav.mindtrace.users.application.port.CredentialRepository
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import io.github.emiliyav.mindtrace.users.domain.user.User
import java.sql.ResultSet
import java.time.ZoneId
import java.util.UUID

class JdbcUserRepository(private val tx: JdbcTransactionRunner) : UserRepository {
    private fun read(row: ResultSet) = User(
        row.uuid("id"), row.getString("email"), row.instant("created_at"),
        ZoneId.of(row.getString("time_zone")),
    )

    override fun findById(id: UUID) = tx.connection().one("SELECT * FROM users WHERE id = ?", id, map = ::read)
    override fun lockById(id: UUID) = tx.connection().one("SELECT * FROM users WHERE id = ? FOR UPDATE", id, map = ::read)
    override fun findByEmail(email: String) = tx.connection().one("SELECT * FROM users WHERE email = ?", email, map = ::read)

    override fun findAll(offset: Int, limit: Int): List<User> {
        page(offset, limit)
        return tx.connection().query("SELECT * FROM users ORDER BY id LIMIT ? OFFSET ?", limit, offset, map = ::read)
    }

    override fun insert(user: User) {
        check(
            tx.connection().write(
                "INSERT INTO users(id,email,created_at,time_zone) VALUES (?,?,?,?)",
                user.id, user.email, user.createdAt, user.timeZone.id,
            ) == 1,
        )
    }

    override fun save(user: User) {
        check(
            tx.connection().write(
                "UPDATE users SET time_zone = ? WHERE id = ?",
                user.timeZone.id, user.id,
            ) == 1,
        )
    }

    override fun deleteById(id: UUID) = tx.connection().write("DELETE FROM users WHERE id = ?", id) == 1
}

class JdbcCredentialRepository(private val tx: JdbcTransactionRunner) : CredentialRepository {
    override fun findPasswordHash(userId: UUID): String? =
        tx.connection().one("SELECT password_hash FROM user_credentials WHERE user_id = ?", userId) { it.getString(1) }

    override fun insert(userId: UUID, encodedHash: String) {
        check(
            tx.connection().write(
                "INSERT INTO user_credentials(user_id,password_hash) VALUES (?,?)",
                userId, encodedHash,
            ) == 1,
        )
    }

    override fun save(userId: UUID, encodedHash: String) {
        check(
            tx.connection().write(
                "UPDATE user_credentials SET password_hash = ? WHERE user_id = ?",
                encodedHash, userId,
            ) == 1,
        )
    }

    override fun deleteByUserId(userId: UUID) =
        tx.connection().write("DELETE FROM user_credentials WHERE user_id = ?", userId) == 1
}
