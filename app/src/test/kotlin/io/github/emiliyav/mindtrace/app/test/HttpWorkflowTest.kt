package io.github.emiliyav.mindtrace.app.test

import io.github.emiliyav.mindtrace.app.AppConfig
import io.github.emiliyav.mindtrace.app.components
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.database
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.migrate
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.JdbcTransactionRunner
import io.github.emiliyav.mindtrace.app.presentation.api
import com.fasterxml.jackson.databind.JsonNode
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.SQLException
import java.util.UUID
import kotlin.test.*

@Testcontainers(disabledWithoutDocker = true)
class HttpWorkflowTest {
    companion object {
        @Container
        @JvmField
        val postgres = PostgreSQLContainer<Nothing>("postgres:16-alpine")
    }

    @Test
    fun realDatabaseHttpWorkflowWithMockLlm() {
        FixtureLlmServer().use { mock ->
            val settings = AppConfig(postgres.jdbcUrl, postgres.username, postgres.password, 4,
                "fixture-only-secret-key-at-least-32-bytes", 8080, mock.endpoint, "fixture-key", "fixture-model", 5)
            database(settings.databaseUrl, settings.databaseUser, settings.databasePassword, settings.poolSize).use { source ->
                migrate(source)
                var token = ""
                var noteId = ""
                var sessionId = ""
                var firstVersionId = ""
                testApplication {
                    application { api(components(settings, source)) }
                    suspend fun expect(response: HttpResponse, status: HttpStatusCode): JsonNode {
                        val body = response.bodyAsText()
                        assertEquals(status, response.status, body)
                        return if (body.isBlank()) json.nodeFactory.nullNode() else json.readTree(body)
                    }
                    expect(client.get("/health"), HttpStatusCode.OK)
                    expect(client.get("/api/v1/notes"), HttpStatusCode.Unauthorized)
                    expect(client.post("/api/v1/auth/register") {
                        contentType(ContentType.Application.Json)
                        setBody(fixture("register.request.json"))
                    }, HttpStatusCode.Created)
                    expect(client.post("/api/v1/auth/register") {
                        contentType(ContentType.Application.Json)
                        setBody(fixture("register.request.json"))
                    }, HttpStatusCode.Conflict)
                    token = expect(client.post("/api/v1/auth/login") {
                        contentType(ContentType.Application.Json)
                        setBody(fixture("login.request.json"))
                    }, HttpStatusCode.OK).path("accessToken").asText()
                    assertTrue(token.isNotBlank())
                    expect(client.post("/api/v1/notes") {
                        bearerAuth(token); contentType(ContentType.Application.Json)
                        setBody("""{"title":"","content":"x"}""")
                    }, HttpStatusCode.BadRequest)
                    val note = expect(client.post("/api/v1/notes") {
                        bearerAuth(token); contentType(ContentType.Application.Json)
                        setBody(fixture("note.request.json"))
                    }, HttpStatusCode.Created)
                    noteId = note.path("id").asText()
                    firstVersionId = note.path("currentVersion").path("id").asText()
                    val root = "/api/v1/notes/$noteId"
                    expect(client.post("$root/reviews") { bearerAuth(token) }, HttpStatusCode.Conflict)
                    val prepared = expect(client.post("$root/prepare") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals("READY", prepared.path("preparationStatus").asText())
                    val starts = coroutineScope {
                        val first = async { client.post("$root/reviews") { bearerAuth(token) } }
                        val second = async { client.post("$root/reviews") { bearerAuth(token) } }
                        listOf(first.await(), second.await())
                    }
                    val session = expect(starts.single { it.status == HttpStatusCode.Created }, HttpStatusCode.Created)
                    sessionId = session.path("id").asText()
                    val existing = expect(starts.single { it.status == HttpStatusCode.OK }, HttpStatusCode.OK)
                    assertEquals(sessionId, existing.path("id").asText())
                    val review = "$root/reviews/$sessionId"

                    mock.failNextAnalysis()
                    expect(client.post("$review/answers") {
                        bearerAuth(token); contentType(ContentType.Application.Json)
                        setBody(fixture("answer-first.request.json"))
                    }, HttpStatusCode.BadGateway)
                    val failed = expect(client.get(review) { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals("FAILED", failed.path("status").asText())
                    assertEquals(1, failed.path("answers").size())
                    val questioning = expect(client.post("$review/resume") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals("QUESTIONING", questioning.path("status").asText())
                    val questionId = questioning.path("pendingQuestion").path("id").asText()
                    assertTrue(questionId.isNotBlank())
                    val second = fixture("answer-second.request.json").replace("{{questionId}}", questionId)
                    val completed = expect(client.post("$review/answers") {
                        bearerAuth(token); contentType(ContentType.Application.Json); setBody(second)
                    }, HttpStatusCode.OK)
                    assertEquals("COMPLETED", completed.path("status").asText())
                    assertEquals(95.0, completed.path("result").path("score").asDouble())
                    assertEquals(100.0, completed.path("coverage").asDouble())
                    val operations = mock.operations()
                    expect(client.post("$review/answers") {
                        bearerAuth(token); contentType(ContentType.Application.Json); setBody(second)
                    }, HttpStatusCode.OK)
                    assertEquals(operations, mock.operations())
                    val schedule = expect(client.get("$root/schedule") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals(1, schedule.path("repetitions").count { it.path("status").asText() == "COMPLETED" })
                    assertEquals(sessionId, schedule.path("repetitions").first { it.path("status").asText() == "COMPLETED" }.path("sessionId").asText())

                    val edit = expect(client.put(root) {
                        bearerAuth(token); contentType(ContentType.Application.Json)
                        setBody("""{"title":"Kafka updated","content":"An offset is immutable within the partition log."}""")
                    }, HttpStatusCode.OK)
                    assertEquals(2, edit.path("currentVersion").path("number").asInt())
                    assertEquals("PENDING", edit.path("preparationStatus").asText())
                    expect(client.get("$root/blueprint?versionId=$firstVersionId") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals(2, expect(client.get("$root/versions") { bearerAuth(token) }, HttpStatusCode.OK).size())

                    val otherEmail = "other@example.com"
                    expect(client.post("/api/v1/auth/register") {
                        contentType(ContentType.Application.Json)
                        setBody(fixture("register.request.json").replace("review-owner@example.com", otherEmail))
                    }, HttpStatusCode.Created)
                    val other = expect(client.post("/api/v1/auth/login") {
                        contentType(ContentType.Application.Json)
                        setBody(fixture("login.request.json").replace("review-owner@example.com", otherEmail))
                    }, HttpStatusCode.OK).path("accessToken").asText()
                    expect(client.get(root) { bearerAuth(other) }, HttpStatusCode.NotFound)
                }

                testApplication {
                    application { api(components(settings, source)) }
                    val root = "/api/v1/notes/$noteId"
                    val review = client.get("$root/reviews/$sessionId") { bearerAuth(token) }
                    assertEquals(HttpStatusCode.OK, review.status)
                    assertEquals("COMPLETED", json.readTree(review.bodyAsText()).path("status").asText())
                    assertEquals(HttpStatusCode.OK, client.get("$root/blueprint?versionId=$firstVersionId") { bearerAuth(token) }.status)
                    assertEquals(HttpStatusCode.NoContent, client.delete(root) { bearerAuth(token) }.status)
                    assertEquals(HttpStatusCode.NotFound, client.get(root) { bearerAuth(token) }.status)
                }
                source.connection.use { connection ->
                    listOf("notes", "note_versions", "assessment_blueprints", "review_sessions", "repetition_schedules", "repetitions").forEach { table ->
                        connection.createStatement().use { statement ->
                            statement.executeQuery("SELECT count(*) FROM $table").use { result ->
                                assertTrue(result.next())
                                assertEquals(0, result.getInt(1), table)
                            }
                        }
                    }
                }
                assertEquals(listOf("prepare", "analyze", "analyze", "question", "analyze", "grade"), mock.operations())
                assertTrue(mock.errors.isEmpty(), mock.errors.toString())
            }
        }
    }

    @Test
    fun flywayConstraintsAreDeferredButRejectInvalidCommitAndRollback() = runBlocking {
        database(postgres.jdbcUrl, postgres.username, postgres.password, 2).use { source ->
            migrate(source)
            val tx = JdbcTransactionRunner(source)
            val userId = UUID.randomUUID()
            assertFailsWith<SQLException> {
                tx.execute {
                    val connection = tx.connection()
                    connection.prepareStatement("INSERT INTO users(id,email,created_at,time_zone) VALUES (?, ?, now(), 'UTC')").use {
                        it.setObject(1, userId); it.setString(2, "rollback-$userId@example.com"); it.executeUpdate()
                    }
                    connection.prepareStatement("INSERT INTO notes(id,owner_id,current_version_id,preparation_status) VALUES (?,?,?,'PENDING')").use {
                        it.setObject(1, UUID.randomUUID()); it.setObject(2, userId); it.setObject(3, UUID.randomUUID()); it.executeUpdate()
                    }
                    Unit
                }
            }
            tx.execute {
                tx.connection().prepareStatement("SELECT count(*) FROM users WHERE id = ?").use {
                    it.setObject(1, userId)
                    it.executeQuery().use { result -> assertTrue(result.next()); assertEquals(0, result.getInt(1)) }
                }
            }
        }
    }
}
