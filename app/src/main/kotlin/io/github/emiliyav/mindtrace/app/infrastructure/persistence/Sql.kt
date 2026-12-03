package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

internal fun PreparedStatement.bind(args: Array<out Any?>) {
    args.forEachIndexed { index, value ->
        setObject(
            index + 1,
            when (value) {
                is Instant -> value.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC)
                is Enum<*> -> value.name
                else -> value
            },
        )
    }
}

internal fun Connection.write(sql: String, vararg args: Any?): Int =
    prepareStatement(sql).use {
        it.bind(args)
        it.executeUpdate()
    }

internal fun <T> Connection.query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { statement ->
        statement.bind(args)
        statement.executeQuery().use { result ->
            buildList { while (result.next()) add(map(result)) }
        }
    }

internal fun <T> Connection.one(sql: String, vararg args: Any?, map: (ResultSet) -> T): T? =
    query(sql, *args, map = map).singleOrNull()

internal fun ResultSet.uuid(name: String): UUID = getObject(name, UUID::class.java)
internal fun ResultSet.uuidOrNull(name: String): UUID? = getObject(name, UUID::class.java)
internal fun ResultSet.instant(name: String): Instant = getObject(name, OffsetDateTime::class.java).toInstant()
internal fun ResultSet.instantOrNull(name: String): Instant? = getObject(name, OffsetDateTime::class.java)?.toInstant()
internal fun ResultSet.date(name: String): LocalDate = getObject(name, LocalDate::class.java)
internal fun ResultSet.dateOrNull(name: String): LocalDate? = getObject(name, LocalDate::class.java)
internal fun ResultSet.doubleOrNull(name: String): Double? = getDouble(name).let { if (wasNull()) null else it }
internal fun page(offset: Int, limit: Int) {
    require(offset >= 0 && limit > 0)
}
