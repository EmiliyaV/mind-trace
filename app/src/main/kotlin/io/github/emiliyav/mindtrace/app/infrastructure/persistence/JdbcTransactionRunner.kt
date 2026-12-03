package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.github.emiliyav.mindtrace.app.application.DuplicateRecord
import io.github.emiliyav.mindtrace.app.application.TransactionRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.SQLException

class JdbcTransactionRunner(private val dataSource: HikariDataSource) : TransactionRunner {
    private val current = ThreadLocal<Connection>()

    fun connection(): Connection = checkNotNull(current.get()) { "Repository call outside transaction" }

    override suspend fun <T> execute(block: () -> T): T = withContext(Dispatchers.IO) {
        check(current.get() == null) { "Nested transactions are not supported" }
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            current.set(connection)
            try {
                val result = block()
                connection.commit()
                result
            } catch (e: Throwable) {
                try {
                    connection.rollback()
                } catch (rollback: Throwable) {
                    e.addSuppressed(rollback)
                }
                if (e is SQLException && e.sqlState == "23505") throw DuplicateRecord("Record already exists")
                throw e
            } finally {
                current.remove()
            }
        }
    }
}

fun database(url: String, username: String, password: String, size: Int): HikariDataSource {
    val config = HikariConfig().apply {
        jdbcUrl = url
        this.username = username
        this.password = password
        maximumPoolSize = size
        minimumIdle = 1
        connectionTimeout = 5000
        poolName = "mindtrace-postgres"
    }
    return HikariDataSource(config)
}

fun migrate(dataSource: HikariDataSource) {
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").cleanDisabled(true).load().migrate()
}
