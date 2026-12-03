package io.github.emiliyav.mindtrace.assessment.domain.session

import io.github.emiliyav.mindtrace.assessment.domain.evaluation.AssessmentResult
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import java.time.Instant
import java.util.UUID

data class ReviewSessionSnapshot(
    val id: UUID,
    val ownerId: UUID,
    val blueprint: AssessmentBlueprint,
    val repetitionId: UUID?,
    val createdAt: Instant,
    val policy: ReviewPolicy,
    val nextDueAt: Instant?,
    val status: SessionStatus,
    val startedAt: Instant?,
    val expiresAt: Instant?,
    val closedAt: Instant?,
    val closureReason: ClosureReason?,
    val result: AssessmentResult?,
    val pendingAnswerId: UUID?,
    val previousStatus: SessionStatus?,
    val progress: Map<UUID, KnowledgeProgress>,
    val answers: List<Answer>,
    val questions: List<Question>,
    val continuationRounds: Int,
    val roundQuestionStart: Int,
    val operationId: UUID?,
    val operationLeaseUntil: Instant?,
)
