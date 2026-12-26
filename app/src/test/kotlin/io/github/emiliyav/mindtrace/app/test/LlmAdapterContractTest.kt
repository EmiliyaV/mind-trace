package io.github.emiliyav.mindtrace.app.test

import io.github.emiliyav.mindtrace.ai.assessmentAi
import io.github.emiliyav.mindtrace.ai.llm.ChatCompletionsClient
import io.github.emiliyav.mindtrace.app.infrastructure.grpc.AiClient
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import io.github.emiliyav.mindtrace.assessment.application.port.AnalysisContext
import io.github.emiliyav.mindtrace.assessment.domain.session.Answer
import io.github.emiliyav.mindtrace.assessment.domain.session.AnswerOrigin
import io.github.emiliyav.mindtrace.assessment.domain.session.EvidenceStatus
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeProgress
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import io.grpc.Status
import io.grpc.StatusException
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LlmAdapterContractTest {
    @Test
    fun sendsPreparedRequestsAndReadsFixtureResponses() = runBlocking {
        FixtureLlmServer().use { mock ->
            ChatCompletionsClient(mock.endpoint, "fixture-key", "fixture-model").use { llm ->
                val server = NettyServerBuilder.forPort(0).addService(assessmentAi(llm)).build().start()
                val channel = NettyChannelBuilder.forAddress("127.0.0.1", server.port).usePlaintext().build()
                try {
                    val client = AiClient(channel, 5)
                    val input = json.readTree(fixture("note.request.json"))
                    val now = Instant.parse("2026-01-01T10:00:00Z")
                    val version = NoteVersion(
                        UUID.randomUUID(), UUID.randomUUID(), 1, input.path("title").asText(),
                        input.path("content").asText(), now,
                    )
                    val ready = assertIs<PreparationOutcome.Ready>(client.prepare(version))
                    val item = ready.blueprint.knowledgeItems.single()
                    val answer = Answer(UUID.randomUUID(), "An offset is a position.", null, AnswerOrigin.FREE_RECALL, now)
                    val context = AnalysisContext(ready.blueprint, mapOf(item.id to KnowledgeProgress(item.id)), null)
                    val response = client.analyze(context, answer)
                    assertEquals(item.id, response.single().knowledgeId)
                    assertEquals(EvidenceStatus.INSUFFICIENT, response.single().evidenceStatus)
                    assertEquals(listOf("position"), response.single().excerpts)
                    mock.failNextAnalysis()
                    assertEquals(Status.Code.UNAVAILABLE, assertFailsWith<StatusException> { client.analyze(context, answer) }.status.code)
                    assertEquals(listOf("prepare", "analyze", "analyze"), mock.operations())
                    assertTrue(mock.errors.isEmpty(), mock.errors.toString())
                } finally {
                    channel.shutdownNow()
                    server.shutdownNow()
                }
            }
        }
    }
}
