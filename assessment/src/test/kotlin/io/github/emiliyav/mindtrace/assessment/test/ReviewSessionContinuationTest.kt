package io.github.emiliyav.mindtrace.assessment.test

import io.github.emiliyav.mindtrace.assessment.domain.session.*
import io.github.emiliyav.mindtrace.notes.domain.blueprint.*
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.*

class ReviewSessionContinuationTest {
    private val now = Instant.parse("2026-12-17T10:00:00Z")
    private val item = KnowledgeItem(
        UUID.randomUUID(), "offset", listOf("position"),
        "position", 1, true, listOf("offset"),
    )
    private val blueprint = AssessmentBlueprint(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        "Kafka", listOf(Aspect(UUID.randomUUID(), "Consumer", listOf(item))),
    )

    @Test
    fun incompleteRoundCanContinueWithoutLosingEvidence() {
        val session = ReviewSession.create(
            UUID.randomUUID(), blueprint, UUID.randomUUID(), now,
            policy = ReviewPolicy(maxQuestions = 1, maxQuestionsPerKnowledge = 1, maxContinuationRounds = 1),
        )
        session.begin(now)
        val first = session.submitAnswer(UUID.randomUUID(), "offset", null, now)
        session.applyAnalysis(
            first.id,
            listOf(
                KnowledgeObservation(
                    item.id, MasteryStatus.PARTIAL,
                    EvidenceStatus.INSUFFICIENT, listOf("offset"),
                ),
            ),
            now,
        )
        val question = Question(UUID.randomUUID(), item.id, "goal", "What does offset mean?")
        session.ask(question, now)
        val second = session.submitAnswer(UUID.randomUUID(), "not sure", question.id, now)
        session.applyAnalysis(
            second.id,
            listOf(
                KnowledgeObservation(
                    item.id, MasteryStatus.UNCERTAIN,
                    EvidenceStatus.INSUFFICIENT, listOf("not sure"),
                ),
            ),
            now,
        )
        assertEquals(SessionStatus.INCOMPLETE, session.status)
        val restored = ReviewSession.restore(session.snapshot())
        restored.resumeIncomplete(now)
        assertEquals(SessionStatus.QUESTIONING, restored.status)
        assertEquals(2, restored.knowledgeProgress.getValue(item.id).evidence.size)
        assertEquals(item.id, restored.nextTarget()?.id)
        assertEquals(1, restored.continuationRounds)
    }

    @Test
    fun expiredLeaseCanBeReplacedAndOldTokenCannotClearNewClaim() {
        val session = ReviewSession.create(UUID.randomUUID(), blueprint, null, now)
        session.begin(now)
        session.submitAnswer(UUID.randomUUID(), "offset", null, now)
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        assertTrue(session.claimOperation(first, now, Duration.ofSeconds(1)))
        assertFalse(session.claimOperation(second, now, Duration.ofSeconds(1)))
        assertTrue(session.claimOperation(second, now.plusSeconds(2), Duration.ofSeconds(1)))
        session.releaseOperation(first)
        assertEquals(second, session.operationId)
        val restored = ReviewSession.restore(session.snapshot())
        restored.interrupt(now.plusSeconds(2))
        assertNull(restored.operationId)
        restored.resume(now.plusSeconds(2))
        assertEquals(SessionStatus.ANALYZING, restored.status)
    }
}
