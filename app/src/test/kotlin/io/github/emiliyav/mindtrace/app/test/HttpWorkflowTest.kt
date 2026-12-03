package io.github.emiliyav.mindtrace.app.test

import com.fasterxml.jackson.databind.JsonNode
import io.github.emiliyav.mindtrace.ai.assessmentAi
import io.github.emiliyav.mindtrace.ai.llm.ChatCompletionsClient
import io.github.emiliyav.mindtrace.app.AppConfig
import io.github.emiliyav.mindtrace.app.application.notes.PreparationRequested
import io.github.emiliyav.mindtrace.app.components
import io.github.emiliyav.mindtrace.app.infrastructure.kafka.PreparationWorker
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.JdbcTransactionRunner
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.database
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.migrate
import io.github.emiliyav.mindtrace.app.presentation.api
import io.github.emiliyav.mindtrace.contracts.SpeechGrpcKt
import io.github.emiliyav.mindtrace.contracts.TranscribeReply
import io.github.emiliyav.mindtrace.contracts.TranscribeRequest
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.*

@Testcontainers(disabledWithoutDocker = true)
class HttpWorkflowTest {
    companion object {
        @Container
        @JvmField
        val postgres = PostgreSQLContainer<Nothing>("postgres:16-alpine")

        @Container
        @JvmField
        val kafka = KafkaContainer("apache/kafka:3.9.1")
    }

    @Test
    fun realDatabaseHttpWorkflowWithMockLlm() {
        FixtureLlmServer().use { mock ->
            ChatCompletionsClient(mock.endpoint, "fixture-key", "fixture-model").use { llm ->
                val ai = NettyServerBuilder.forPort(0).addService(assessmentAi(llm)).build().start()
                val speech = NettyServerBuilder.forPort(0).addService(
                    object : SpeechGrpcKt.SpeechCoroutineImplBase() {
                        override suspend fun transcribe(request: TranscribeRequest): TranscribeReply {
                            check(request.audio.toStringUtf8() == "audio fixture" && request.contentType == "audio/wav")
                            return TranscribeReply.newBuilder().setText("It is the position of a record in a partition.").build()
                        }
                    },
                ).build().start()
                try {
                    completeReviewWorkflow(mock, ai.port, speech.port)
                } finally {
                    speech.shutdownNow()
                    ai.shutdownNow()
                }
            }
        }
    }

    private fun completeReviewWorkflow(mock: FixtureLlmServer, aiPort: Int, speechPort: Int) {
        val settings = settings(aiPort, speechPort)
        database(settings.databaseUrl, settings.databaseUser, settings.databasePassword, settings.poolSize).use { source ->
            migrate(source)
            var token = ""
            var noteId = ""
            var sessionId = ""
            var firstVersionId = ""
            components(settings, source).use { dependencies ->
                testApplication {
                    application { api(dependencies) }
                    suspend fun expect(response: HttpResponse, status: HttpStatusCode): JsonNode {
                        val body = response.bodyAsText()
                        assertEquals(status, response.status, body)
                        return if (body.isBlank()) json.nodeFactory.nullNode() else json.readTree(body)
                    }
                    eventually { client.get("/health").status == HttpStatusCode.OK }
                    expect(client.get("/health"), HttpStatusCode.OK)
                    expect(client.get("/api/v1/notes"), HttpStatusCode.Unauthorized)
                    expect(
                        client.post("/api/v1/auth/register") {
                            contentType(ContentType.Application.Json)
                            setBody(fixture("register.request.json"))
                        },
                        HttpStatusCode.Created,
                    )
                    expect(
                        client.post("/api/v1/auth/register") {
                            contentType(ContentType.Application.Json)
                            setBody(fixture("register.request.json"))
                        },
                        HttpStatusCode.Conflict,
                    )
                    token = expect(
                        client.post("/api/v1/auth/login") {
                            contentType(ContentType.Application.Json)
                            setBody(fixture("login.request.json"))
                        },
                        HttpStatusCode.OK,
                    ).path("accessToken").asText()
                    assertTrue(token.isNotBlank())
                    expect(
                        client.post("/api/v1/notes") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("""{"title":"","content":"x"}""")
                        },
                        HttpStatusCode.BadRequest,
                    )
                    val note = expect(
                        client.post("/api/v1/notes") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(fixture("note.request.json"))
                        },
                        HttpStatusCode.Created,
                    )
                    noteId = note.path("id").asText()
                    firstVersionId = note.path("currentVersion").path("id").asText()
                    val root = "/api/v1/notes/$noteId"
                    expect(client.post("$root/reviews") { bearerAuth(token) }, HttpStatusCode.Conflict)
                    val accepted = expect(client.post("$root/prepare") { bearerAuth(token) }, HttpStatusCode.Accepted)
                    assertEquals("PREPARING", accepted.path("preparationStatus").asText())
                    eventually {
                        expect(client.get(root) { bearerAuth(token) }, HttpStatusCode.OK).path("preparationStatus").asText() == "READY"
                    }
                    val prepared = expect(client.get(root) { bearerAuth(token) }, HttpStatusCode.OK)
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
                    expect(
                        client.post("$review/answers") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(fixture("answer-first.request.json"))
                        },
                        HttpStatusCode.BadGateway,
                    )
                    val failed = expect(client.get(review) { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals("FAILED", failed.path("status").asText())
                    assertEquals(1, failed.path("answers").size())
                    val questioning = expect(client.post("$review/resume") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals("QUESTIONING", questioning.path("status").asText())
                    val questionId = questioning.path("pendingQuestion").path("id").asText()
                    assertTrue(questionId.isNotBlank())
                    val second = fixture("answer-second.request.json").replace("{{questionId}}", questionId)
                    val voiceAnswerId = json.readTree(second).path("answerId").asText()
                    val completed = expect(
                        client.post("$review/answers/audio?answerId=$voiceAnswerId&questionId=$questionId") {
                            bearerAuth(token)
                            contentType(ContentType.parse("audio/wav"))
                            setBody("audio fixture".toByteArray())
                        },
                        HttpStatusCode.OK,
                    )
                    assertEquals("It is the position of a record in a partition.", completed.path("answers").last().path("text").asText())
                    assertEquals("COMPLETED", completed.path("status").asText())
                    assertEquals(95.0, completed.path("result").path("score").asDouble())
                    assertEquals(100.0, completed.path("coverage").asDouble())
                    val operations = mock.operations()
                    expect(
                        client.post("$review/answers") {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody(second)
                        },
                        HttpStatusCode.OK,
                    )
                    assertEquals(operations, mock.operations())
                    val schedule = expect(client.get("$root/schedule") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals(1, schedule.path("repetitions").count { it.path("status").asText() == "COMPLETED" })
                    assertEquals(sessionId, schedule.path("repetitions").first { it.path("status").asText() == "COMPLETED" }.path("sessionId").asText())

                    val edit = expect(
                        client.put(root) {
                            bearerAuth(token)
                            contentType(ContentType.Application.Json)
                            setBody("""{"title":"Kafka updated","content":"An offset is immutable within the partition log."}""")
                        },
                        HttpStatusCode.OK,
                    )
                    assertEquals(2, edit.path("currentVersion").path("number").asInt())
                    assertEquals("PENDING", edit.path("preparationStatus").asText())
                    expect(client.get("$root/blueprint?versionId=$firstVersionId") { bearerAuth(token) }, HttpStatusCode.OK)
                    assertEquals(2, expect(client.get("$root/versions") { bearerAuth(token) }, HttpStatusCode.OK).size())

                    val otherEmail = "other@example.com"
                    expect(
                        client.post("/api/v1/auth/register") {
                            contentType(ContentType.Application.Json)
                            setBody(fixture("register.request.json").replace("review-owner@example.com", otherEmail))
                        },
                        HttpStatusCode.Created,
                    )
                    val other = expect(
                        client.post("/api/v1/auth/login") {
                            contentType(ContentType.Application.Json)
                            setBody(fixture("login.request.json").replace("review-owner@example.com", otherEmail))
                        },
                        HttpStatusCode.OK,
                    ).path("accessToken").asText()
                    expect(client.get(root) { bearerAuth(other) }, HttpStatusCode.NotFound)
                }
            }
            components(settings, source).use { dependencies ->
                testApplication {
                    application { api(dependencies) }
                    val root = "/api/v1/notes/$noteId"
                    val review = client.get("$root/reviews/$sessionId") { bearerAuth(token) }
                    assertEquals(HttpStatusCode.OK, review.status)
                    assertEquals("COMPLETED", json.readTree(review.bodyAsText()).path("status").asText())
                    assertEquals(HttpStatusCode.OK, client.get("$root/blueprint?versionId=$firstVersionId") { bearerAuth(token) }.status)
                    assertEquals(HttpStatusCode.NoContent, client.delete(root) { bearerAuth(token) }.status)
                    assertEquals(HttpStatusCode.NotFound, client.get(root) { bearerAuth(token) }.status)
                }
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

    @Test
    fun preparationSurvivesRedeliveryAndRejectsStaleResultsAndAiOutage() {
        FixtureLlmServer().use { mock ->
            ChatCompletionsClient(mock.endpoint, "fixture-key", "fixture-model").use { llm ->
                fun ai(port: Int) = NettyServerBuilder.forPort(port).addService(assessmentAi(llm)).build().start()
                val original = ai(0)
                val port = original.port
                val settings = settings(port, 9091)
                database(settings.databaseUrl, settings.databaseUser, settings.databasePassword, settings.poolSize).use { source ->
                    migrate(source)
                    try {
                        components(settings, source).use { dependencies ->
                            testApplication {
                                application { api(dependencies) }
                                val email = "preparation-cases@example.com"
                                fun registration(name: String) = fixture(name).replace("review-owner@example.com", email)
                                assertEquals(
                                    HttpStatusCode.Created,
                                    client.post("/api/v1/auth/register") {
                                        contentType(ContentType.Application.Json)
                                        setBody(registration("register.request.json"))
                                    }.status,
                                )
                                val login = client.post("/api/v1/auth/login") {
                                    contentType(ContentType.Application.Json)
                                    setBody(registration("login.request.json"))
                                }
                                assertEquals(HttpStatusCode.OK, login.status)
                                val token = json.readTree(login.bodyAsText()).path("accessToken").asText()
                                val note = client.post("/api/v1/notes") {
                                    bearerAuth(token)
                                    contentType(ContentType.Application.Json)
                                    setBody(fixture("note.request.json"))
                                }
                                assertEquals(HttpStatusCode.Created, note.status)
                                val snapshot = json.readTree(note.bodyAsText())
                                val id = UUID.fromString(snapshot.path("id").asText())
                                val firstVersion = UUID.fromString(snapshot.path("currentVersion").path("id").asText())
                                val root = "/api/v1/notes/$id"
                                suspend fun prepare() {
                                    val response = client.post("$root/prepare") { bearerAuth(token) }
                                    assertEquals(HttpStatusCode.Accepted, response.status)
                                    assertEquals(root, response.headers[HttpHeaders.Location])
                                }
                                suspend fun status(): String {
                                    val response = client.get(root) { bearerAuth(token) }
                                    assertEquals(HttpStatusCode.OK, response.status)
                                    return json.readTree(response.bodyAsText()).path("preparationStatus").asText()
                                }

                                val gate = mock.delayPreparation()
                                prepare()
                                val stale = try {
                                    assertTrue(gate.entered.await(20, TimeUnit.SECONDS))
                                    val attempt = source.connection.use { connection ->
                                        connection.prepareStatement("SELECT preparation_attempt_id FROM notes WHERE id = ?").use {
                                            it.setObject(1, id)
                                            it.executeQuery().use { result ->
                                                assertTrue(result.next())
                                                result.getObject(1, UUID::class.java)
                                            }
                                        }
                                    }
                                    prepare()
                                    assertEquals(
                                        HttpStatusCode.OK,
                                        client.put(root) {
                                            bearerAuth(token)
                                            contentType(ContentType.Application.Json)
                                            setBody(fixture("note.request.json"))
                                        }.status,
                                    )
                                    PreparationRequested(attempt, id, firstVersion)
                                } finally {
                                    gate.release.countDown()
                                }

                                redeliver(stale)
                                assertEquals("PENDING", status())
                                assertEquals(
                                    HttpStatusCode.NotFound,
                                    client.get("$root/blueprint?versionId=$firstVersion") {
                                        bearerAuth(token)
                                    }.status,
                                )
                                assertEquals(listOf("prepare"), mock.operations())

                                original.shutdownNow()
                                assertTrue(original.awaitTermination(5, TimeUnit.SECONDS))
                                prepare()
                                eventually { status() == "ANALYSIS_FAILED" }
                                assertEquals(listOf("prepare"), mock.operations())

                                val restarted = ai(port)
                                try {
                                    mock.failPreparations(2)
                                    val readyGate = mock.delayPreparation()
                                    prepare()
                                    val current = try {
                                        assertTrue(readyGate.entered.await(20, TimeUnit.SECONDS))
                                        source.connection.use { connection ->
                                            connection.prepareStatement(
                                                "SELECT preparation_attempt_id, current_version_id FROM notes WHERE id = ?",
                                            ).use {
                                                it.setObject(1, id)
                                                it.executeQuery().use { result ->
                                                    assertTrue(result.next())
                                                    PreparationRequested(
                                                        result.getObject(1, UUID::class.java),
                                                        id, result.getObject(2, UUID::class.java),
                                                    )
                                                }
                                            }
                                        }
                                    } finally {
                                        readyGate.release.countDown()
                                    }
                                    eventually { status() == "READY" }
                                    val blueprint = client.get("$root/blueprint") { bearerAuth(token) }.bodyAsText()
                                    redeliver(current)
                                    assertEquals(blueprint, client.get("$root/blueprint") { bearerAuth(token) }.bodyAsText())
                                    assertEquals(List(4) { "prepare" }, mock.operations())
                                    assertEquals(HttpStatusCode.NoContent, client.delete(root) { bearerAuth(token) }.status)
                                } finally {
                                    restarted.shutdownNow()
                                }
                            }
                        }
                    } finally {
                        original.shutdownNow()
                    }
                }
            }
        }
    }

    private fun settings(aiPort: Int, speechPort: Int) = AppConfig(
        postgres.jdbcUrl, postgres.username, postgres.password, 4,
        "fixture-only-secret-key-at-least-32-bytes", 8080, "127.0.0.1:$aiPort", "127.0.0.1:$speechPort",
        kafka.bootstrapServers, aiTimeoutSeconds = 5, speechTimeoutSeconds = 5,
    )

    private suspend fun eventually(assertion: suspend () -> Boolean) = withTimeout(30_000) {
        while (!assertion()) delay(100)
    }

    private suspend fun redeliver(event: PreparationRequested) {
        val config = mapOf("bootstrap.servers" to kafka.bootstrapServers)
        val sent = KafkaProducer<String, String>(
            config + mapOf(
                "key.serializer" to "org.apache.kafka.common.serialization.StringSerializer",
                "value.serializer" to "org.apache.kafka.common.serialization.StringSerializer",
            ),
        ).use {
            it.send(ProducerRecord(PreparationWorker.TOPIC, event.noteId.toString(), json.writeValueAsString(event)))
                .get(5, TimeUnit.SECONDS)
        }
        val partition = TopicPartition(sent.topic(), sent.partition())
        Admin.create(config).use { admin ->
            eventually {
                val offsets = admin.listConsumerGroupOffsets(PreparationWorker.GROUP)
                    .partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS)
                (offsets[partition]?.offset() ?: 0) > sent.offset()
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
                        it.setObject(1, userId)
                        it.setString(2, "rollback-$userId@example.com")
                        it.executeUpdate()
                    }
                    connection.prepareStatement("INSERT INTO notes(id,owner_id,current_version_id,preparation_status) VALUES (?,?,?,'PENDING')").use {
                        it.setObject(1, UUID.randomUUID())
                        it.setObject(2, userId)
                        it.setObject(3, UUID.randomUUID())
                        it.executeUpdate()
                    }
                    Unit
                }
            }
            tx.execute {
                tx.connection().prepareStatement("SELECT count(*) FROM users WHERE id = ?").use {
                    it.setObject(1, userId)
                    it.executeQuery().use { result ->
                        assertTrue(result.next())
                        assertEquals(0, result.getInt(1))
                    }
                }
            }
        }
    }
}
