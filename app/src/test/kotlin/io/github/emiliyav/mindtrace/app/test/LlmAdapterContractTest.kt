package io.github.emiliyav.mindtrace.app.test

import io.github.emiliyav.mindtrace.app.infrastructure.llm.ChatCompletionsClient
import io.github.emiliyav.mindtrace.app.infrastructure.llm.LlmBlueprintPreparer
import io.github.emiliyav.mindtrace.app.infrastructure.llm.LlmAssessmentIntelligence
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import io.github.emiliyav.mindtrace.assessment.application.port.AnalysisContext
import io.github.emiliyav.mindtrace.assessment.domain.session.Answer
import io.github.emiliyav.mindtrace.assessment.domain.session.AnswerOrigin
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeProgress
import io.github.emiliyav.mindtrace.assessment.domain.session.EvidenceStatus
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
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
            val client = ChatCompletionsClient(mock.endpoint, "fixture-key", "fixture-model")
            val input = json.readTree(fixture("note.request.json"))
            val now = Instant.parse("2026-01-01T10:00:00Z")
            val version = NoteVersion(UUID.randomUUID(), UUID.randomUUID(), 1, input.path("title").asText(),
                input.path("content").asText(), now)
            val ready = assertIs<PreparationOutcome.Ready>(LlmBlueprintPreparer(client).prepare(version))
            val item = ready.blueprint.knowledgeItems.single()
            val answer = Answer(UUID.randomUUID(), "An offset is a position.", null, AnswerOrigin.FREE_RECALL, now)
            val context = AnalysisContext(ready.blueprint, mapOf(item.id to KnowledgeProgress(item.id)), null)
            val response = LlmAssessmentIntelligence(client).analyze(context, answer)
            assertEquals(item.id, response.single().knowledgeId)
            assertEquals(EvidenceStatus.INSUFFICIENT, response.single().evidenceStatus)
            assertEquals(listOf("position"), response.single().excerpts)
            mock.failNextAnalysis()
            assertFailsWith<IllegalStateException> { LlmAssessmentIntelligence(client).analyze(context, answer) }
            assertEquals(listOf("prepare", "analyze", "analyze"), mock.operations())
            assertTrue(mock.errors.isEmpty(), mock.errors.toString())
        }
    }
}
