package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import io.github.emiliyav.mindtrace.assessment.domain.evaluation.*
import io.github.emiliyav.mindtrace.assessment.domain.session.*
import io.github.emiliyav.mindtrace.notes.domain.blueprint.*
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.SchedulingPolicy
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class StoredKnowledge(
    val id: UUID,
    val description: String,
    val criteria: List<String>,
    val expectedAnswer: String,
    val weight: Int,
    val required: Boolean,
    val sourceFragments: List<String>,
) {
    fun domain() = KnowledgeItem(id, description, criteria, expectedAnswer, weight, required, sourceFragments)

    companion object {
        fun from(item: KnowledgeItem) = StoredKnowledge(
            item.id, item.description, item.criteria,
            item.expectedAnswer, item.weight, item.required, item.sourceFragments,
        )
    }
}

data class StoredAspect(val id: UUID, val title: String, val knowledgeItems: List<StoredKnowledge>) {
    fun domain() = Aspect(id, title, knowledgeItems.map { it.domain() })

    companion object {
        fun from(aspect: Aspect) = StoredAspect(aspect.id, aspect.title, aspect.knowledgeItems.map { StoredKnowledge.from(it) })
    }
}

data class StoredProgress(
    val knowledgeId: UUID,
    val masteryStatus: MasteryStatus,
    val evidenceStatus: EvidenceStatus,
    val evidence: List<Evidence>,
) {
    fun domain() = KnowledgeProgress(knowledgeId, masteryStatus, evidenceStatus, evidence)

    companion object {
        fun from(p: KnowledgeProgress) = StoredProgress(p.knowledgeId, p.masteryStatus, p.evidenceStatus, p.evidence)
    }
}

data class StoredScore(
    val knowledgeId: UUID,
    val quality: Int,
    val origin: AnswerOrigin?,
    val independence: Double,
    val explanation: String,
) {
    fun domain() = KnowledgeScore(knowledgeId, quality, origin, independence, explanation)

    companion object {
        fun from(s: KnowledgeScore) = StoredScore(s.knowledgeId, s.quality, s.origin, s.independence, s.explanation)
    }
}

data class StoredResult(
    val kind: AssessmentKind,
    val score: Double,
    val coverage: Double,
    val explanation: String,
    val knowledgeScores: List<StoredScore>,
    val insufficientlyMasteredIds: List<UUID>,
) {
    fun domain() = restoreAssessmentResult(
        kind, score, coverage, explanation,
        knowledgeScores.map { it.domain() }, insufficientlyMasteredIds,
    )

    companion object {
        fun from(r: AssessmentResult) = StoredResult(
            r.kind, r.score, r.coverage, r.explanation,
            r.knowledgeScores.map { StoredScore.from(it) }, r.insufficientlyMasteredIds,
        )
    }
}

data class StoredReviewPolicy(
    val minimumCoverage: Double,
    val maxQuestionsPerKnowledge: Int,
    val maxQuestions: Int,
    val maxDuration: String,
    val maxContinuationRounds: Int,
) {
    fun domain() = ReviewPolicy(
        minimumCoverage, maxQuestionsPerKnowledge, maxQuestions,
        Duration.parse(maxDuration), maxContinuationRounds,
    )

    companion object {
        fun from(p: ReviewPolicy) = StoredReviewPolicy(
            p.minimumCoverage, p.maxQuestionsPerKnowledge,
            p.maxQuestions, p.maxDuration.toString(), p.maxContinuationRounds,
        )
    }
}

data class StoredReviewState(
    val schemaVersion: Int,
    val policy: StoredReviewPolicy,
    val nextDueAt: Instant?,
    val startedAt: Instant?,
    val expiresAt: Instant?,
    val closedAt: Instant?,
    val closureReason: ClosureReason?,
    val result: StoredResult?,
    val pendingAnswerId: UUID?,
    val previousStatus: SessionStatus?,
    val progress: List<StoredProgress>,
    val answers: List<Answer>,
    val questions: List<Question>,
    val continuationRounds: Int,
    val roundQuestionStart: Int,
    val operationId: UUID?,
    val operationLeaseUntil: Instant?,
) {
    fun domain(
        id: UUID, ownerId: UUID, blueprint: AssessmentBlueprint, repetitionId: UUID?,
        createdAt: Instant, status: SessionStatus,
    ): ReviewSession {
        require(schemaVersion == 1)
        require(progress.map { it.knowledgeId }.distinct().size == progress.size)
        return ReviewSession.restore(
            ReviewSessionSnapshot(
                id, ownerId, blueprint, repetitionId, createdAt, policy.domain(), nextDueAt, status,
                startedAt, expiresAt, closedAt, closureReason, result?.domain(), pendingAnswerId, previousStatus,
                progress.associate { it.knowledgeId to it.domain() }, answers, questions, continuationRounds,
                roundQuestionStart, operationId, operationLeaseUntil,
            ),
        )
    }

    companion object {
        fun from(session: ReviewSession): StoredReviewState {
            val s = session.snapshot()
            return StoredReviewState(
                1, StoredReviewPolicy.from(s.policy), s.nextDueAt,
                s.startedAt, s.expiresAt, s.closedAt, s.closureReason, s.result?.let { StoredResult.from(it) },
                s.pendingAnswerId, s.previousStatus, s.progress.values.map { StoredProgress.from(it) },
                s.answers, s.questions, s.continuationRounds, s.roundQuestionStart, s.operationId, s.operationLeaseUntil,
            )
        }
    }
}

data class StoredSchedulingPolicy(
    val offsets: List<Long>,
    val weakThreshold: Double,
    val confidentThreshold: Double,
    val extraDays: Long,
) {
    fun domain() = SchedulingPolicy(offsets, weakThreshold, confidentThreshold, extraDays)

    companion object {
        fun from(p: SchedulingPolicy) = StoredSchedulingPolicy(p.offsets, p.weakThreshold, p.confidentThreshold, p.extraDays)
    }
}
