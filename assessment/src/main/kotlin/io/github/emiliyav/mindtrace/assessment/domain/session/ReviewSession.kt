package io.github.emiliyav.mindtrace.assessment.domain.session

import io.github.emiliyav.mindtrace.assessment.domain.evaluation.AssessmentKind
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.AssessmentResult
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.KnowledgeGrade
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.ScoringPolicy
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.blueprint.KnowledgeItem
import java.time.Duration
import java.time.Instant
import java.util.UUID

class ReviewSession private constructor(
    val id: UUID,
    val ownerId: UUID,
    val blueprint: AssessmentBlueprint,
    val repetitionId: UUID?,
    val createdAt: Instant,
    val policy: ReviewPolicy,
    val nextDueAt: Instant?,
) {
    val noteId: UUID get() = blueprint.noteId
    val noteVersionId: UUID get() = blueprint.noteVersionId
    var status: SessionStatus = SessionStatus.CREATED
        private set
    var startedAt: Instant? = null
        private set
    var expiresAt: Instant? = null
        private set
    var closedAt: Instant? = null
        private set
    var closureReason: ClosureReason? = null
        private set
    var result: AssessmentResult? = null
        private set
    var pendingAnswerId: UUID? = null
        private set
    var previousStatus: SessionStatus? = null
        private set
    var continuationRounds: Int = 0
        private set
    var roundQuestionStart: Int = 0
        private set
    var operationId: UUID? = null
        private set
    var operationLeaseUntil: Instant? = null
        private set
    val canContinueIncomplete: Boolean
        get() = status == SessionStatus.INCOMPLETE && continuationRounds < policy.maxContinuationRounds
    private val progressById = blueprint.knowledgeItems.associate { it.id to KnowledgeProgress(it.id) }.toMutableMap()
    private val answerHistory = mutableListOf<Answer>()
    private val questionHistory = mutableListOf<Question>()
    val knowledgeProgress: Map<UUID, KnowledgeProgress> get() = java.util.Map.copyOf(progressById)
    val answers: List<Answer> get() = java.util.List.copyOf(answerHistory)
    val questions: List<Question> get() = java.util.List.copyOf(questionHistory)
    val coverage: Double get() = policy.coverage(blueprint, progressById)
    val isClosed: Boolean get() = status == SessionStatus.COMPLETED || status == SessionStatus.ABANDONED

    fun begin(now: Instant) {
        check(status == SessionStatus.CREATED)
        require(!now.isBefore(createdAt))
        val deadline = minOf(now.plus(policy.maxDuration), nextDueAt ?: Instant.MAX)
        require(deadline.isAfter(now))
        startedAt = now
        expiresAt = deadline
        status = SessionStatus.FREE_RECALL
    }

    fun isExpired(now: Instant): Boolean = expiresAt?.let { !now.isBefore(it) } ?: false

    fun nextTarget(): KnowledgeItem? {
        if (status != SessionStatus.QUESTIONING || awaitingQuestion() != null) return null
        return policy.nextTarget(blueprint, progressById, questionHistory.drop(roundQuestionStart))
    }

    fun claimOperation(id: UUID, now: Instant, lease: Duration): Boolean {
        ensureOpen(now)
        require(!lease.isZero && !lease.isNegative)
        check(status in setOf(SessionStatus.ANALYZING, SessionStatus.QUESTIONING, SessionStatus.EVALUATING, SessionStatus.INCOMPLETE))
        if (operationLeaseUntil?.isAfter(now) == true) return false
        operationId = id
        operationLeaseUntil = now.plus(lease)
        return true
    }

    fun releaseOperation(id: UUID) {
        if (operationId == id) clearOperation()
    }

    private fun clearOperation() {
        operationId = null
        operationLeaseUntil = null
    }

    fun ask(question: Question, now: Instant, allowRepeatedGoal: Boolean = false) {
        ensureOpen(now)
        check(status == SessionStatus.QUESTIONING)
        check(awaitingQuestion() == null)
        check(nextTarget()?.id == question.knowledgeId)
        require(questionHistory.none { it.id == question.id })
        require(
            allowRepeatedGoal ||
                questionHistory.none {
                    it.knowledgeId == question.knowledgeId && it.goal.trim().equals(question.goal.trim(), ignoreCase = true)
                },
        )
        questionHistory.add(question)
        clearOperation()
    }

    fun submitAnswer(answerId: UUID, text: String, questionId: UUID?, now: Instant): Answer {
        ensureOpen(now)
        check(status == SessionStatus.FREE_RECALL || status == SessionStatus.QUESTIONING)
        require(answerHistory.none { it.id == answerId })
        val question = if (status == SessionStatus.QUESTIONING) requireNotNull(awaitingQuestion()) else null
        require(questionId == question?.id)
        val origin = when {
            question == null -> AnswerOrigin.FREE_RECALL
            question.leading -> AnswerOrigin.LEADING_QUESTION
            else -> AnswerOrigin.NEUTRAL_QUESTION
        }
        val answer = Answer(answerId, text, questionId, origin, now)
        answerHistory.add(answer)
        pendingAnswerId = answer.id
        status = SessionStatus.ANALYZING
        clearOperation()
        return answer
    }

    fun applyAnalysis(answerId: UUID, observations: List<KnowledgeObservation>, now: Instant) {
        ensureOpen(now)
        check(status == SessionStatus.ANALYZING && pendingAnswerId == answerId)
        val answer = answerHistory.last()
        require(observations.distinctBy { it.knowledgeId }.size == observations.size)
        val changes = observations.associate { observation ->
            val current = requireNotNull(progressById[observation.knowledgeId])
            require(observation.excerpts.all { it in answer.text })
            observation.knowledgeId to current.withObservation(observation, answerId)
        }
        progressById.putAll(changes)
        clearOperation()
        pendingAnswerId = null
        status = when {
            policy.isSufficient(blueprint, progressById) -> SessionStatus.EVALUATING
            policy.nextTarget(blueprint, progressById, questionHistory.drop(roundQuestionStart)) != null -> SessionStatus.QUESTIONING
            else -> SessionStatus.INCOMPLETE
        }
    }

    fun complete(grades: List<KnowledgeGrade>, explanation: String, now: Instant, scoring: ScoringPolicy = ScoringPolicy()): AssessmentResult {
        ensureOpen(now)
        check(status == SessionStatus.EVALUATING && policy.isSufficient(blueprint, progressById))
        val finalResult = scoring.evaluate(blueprint, progressById, answerHistory, grades, AssessmentKind.FINAL, coverage, explanation)
        clearOperation()
        result = finalResult
        status = SessionStatus.COMPLETED
        closedAt = now
        return finalResult
    }

    fun preliminary(grades: List<KnowledgeGrade>, explanation: String, scoring: ScoringPolicy = ScoringPolicy()): AssessmentResult {
        check(status != SessionStatus.COMPLETED)
        return scoring.evaluate(blueprint, progressById, answerHistory, grades, AssessmentKind.PRELIMINARY, coverage, explanation)
    }

    fun recordPreliminary(grades: List<KnowledgeGrade>, explanation: String, now: Instant, scoring: ScoringPolicy = ScoringPolicy()): AssessmentResult {
        ensureOpen(now)
        check(status == SessionStatus.INCOMPLETE)
        val preliminary = preliminary(grades, explanation, scoring)
        result = preliminary
        clearOperation()
        return preliminary
    }

    fun resumeIncomplete(now: Instant) {
        ensureOpen(now)
        check(canContinueIncomplete)
        check(policy.nextTarget(blueprint, progressById, emptyList()) != null)
        continuationRounds++
        roundQuestionStart = questionHistory.size
        result = null
        clearOperation()
        status = SessionStatus.QUESTIONING
    }

    fun interrupt(now: Instant) = pause(SessionStatus.INTERRUPTED, now)
    fun fail(now: Instant) = pause(SessionStatus.FAILED, now)

    fun resume(now: Instant) {
        ensureOpen(now)
        check(status == SessionStatus.INTERRUPTED || status == SessionStatus.FAILED)
        clearOperation()
        status = requireNotNull(previousStatus)
        previousStatus = null
    }

    fun abandon(reason: ClosureReason, now: Instant, grades: List<KnowledgeGrade>? = null, explanation: String = "Review ended before completion", scoring: ScoringPolicy = ScoringPolicy()) {
        check(!isClosed)
        require(!now.isBefore(createdAt))
        require(reason != ClosureReason.EXPIRED || isExpired(now))
        val preliminary = grades?.let { preliminary(it, explanation, scoring) }
        result = preliminary ?: result?.takeIf { it.kind == AssessmentKind.PRELIMINARY }
        clearOperation()
        closureReason = reason
        pendingAnswerId = null
        previousStatus = null
        status = SessionStatus.ABANDONED
        closedAt = now
    }

    private fun awaitingQuestion(): Question? = questionHistory.lastOrNull()?.takeIf { question ->
        answerHistory.none { it.questionId == question.id }
    }

    private fun pause(target: SessionStatus, now: Instant) {
        ensureOpen(now)
        check(status in setOf(SessionStatus.FREE_RECALL, SessionStatus.ANALYZING, SessionStatus.QUESTIONING, SessionStatus.EVALUATING))
        clearOperation()
        previousStatus = status
        status = target
    }

    private fun ensureOpen(now: Instant) {
        check(!isClosed && !isExpired(now))
        require(!now.isBefore(createdAt))
    }

    fun snapshot(): ReviewSessionSnapshot = ReviewSessionSnapshot(
        id, ownerId, blueprint, repetitionId, createdAt, policy, nextDueAt, status,
        startedAt, expiresAt, closedAt, closureReason, result, pendingAnswerId, previousStatus,
        knowledgeProgress, answers, questions, continuationRounds, roundQuestionStart, operationId, operationLeaseUntil,
    )

    companion object {
        fun restore(snapshot: ReviewSessionSnapshot): ReviewSession {
            val s = snapshot
            require(s.progress.keys == s.blueprint.knowledgeItems.map { it.id }.toSet())
            require(s.progress.all { (id, progress) -> progress.knowledgeId == id })
            require(s.answers.map { it.id }.distinct().size == s.answers.size)
            require(s.questions.map { it.id }.distinct().size == s.questions.size)
            require(s.questions.all { s.blueprint.findKnowledge(it.knowledgeId) != null })
            val byAnswer = s.answers.associateBy { it.id }
            val byQuestion = s.questions.associateBy { it.id }
            require(s.answers.all { answer -> answer.questionId == null || answer.questionId in byQuestion })
            require(s.answers.mapNotNull { it.questionId }.distinct().size == s.answers.count { it.questionId != null })
            require(
                s.progress.values.flatMap { it.evidence }.all { evidence ->
                    byAnswer[evidence.answerId]?.text?.contains(evidence.excerpt) == true
                },
            )
            require(s.pendingAnswerId == null || s.pendingAnswerId in byAnswer)
            require(
                (s.status == SessionStatus.ANALYZING || s.previousStatus == SessionStatus.ANALYZING) ==
                    (s.pendingAnswerId != null),
            )
            require((s.status in setOf(SessionStatus.INTERRUPTED, SessionStatus.FAILED)) == (s.previousStatus != null))
            require(
                s.previousStatus == null ||
                    s.previousStatus in setOf(
                        SessionStatus.FREE_RECALL, SessionStatus.ANALYZING, SessionStatus.QUESTIONING, SessionStatus.EVALUATING,
                    ),
            )
            require((s.startedAt == null) == (s.expiresAt == null))
            require(s.startedAt == null || !s.startedAt.isBefore(s.createdAt))
            require(s.startedAt == null || checkNotNull(s.expiresAt).isAfter(s.startedAt))
            require(s.status in setOf(SessionStatus.CREATED, SessionStatus.ABANDONED) || s.startedAt != null)
            require((s.status in setOf(SessionStatus.COMPLETED, SessionStatus.ABANDONED)) == (s.closedAt != null))
            require((s.status == SessionStatus.ABANDONED) == (s.closureReason != null))
            require(s.status != SessionStatus.COMPLETED || s.result?.kind == AssessmentKind.FINAL)
            require(s.status == SessionStatus.COMPLETED || s.result?.kind != AssessmentKind.FINAL)
            require(s.continuationRounds in 0..s.policy.maxContinuationRounds)
            require(s.roundQuestionStart in 0..s.questions.size)
            require(s.continuationRounds > 0 || s.roundQuestionStart == 0)
            require((s.operationId == null) == (s.operationLeaseUntil == null))
            require(
                s.operationId == null ||
                    s.status in setOf(
                        SessionStatus.ANALYZING, SessionStatus.QUESTIONING, SessionStatus.EVALUATING, SessionStatus.INCOMPLETE,
                    ),
            )
            return ReviewSession(s.id, s.ownerId, s.blueprint, s.repetitionId, s.createdAt, s.policy, s.nextDueAt).also {
                it.status = s.status
                it.startedAt = s.startedAt
                it.expiresAt = s.expiresAt
                it.closedAt = s.closedAt
                it.closureReason = s.closureReason
                it.result = s.result
                it.pendingAnswerId = s.pendingAnswerId
                it.previousStatus = s.previousStatus
                it.progressById.putAll(s.progress)
                it.answerHistory.addAll(s.answers)
                it.questionHistory.addAll(s.questions)
                it.continuationRounds = s.continuationRounds
                it.roundQuestionStart = s.roundQuestionStart
                it.operationId = s.operationId
                it.operationLeaseUntil = s.operationLeaseUntil
            }
        }

        fun create(
            ownerId: UUID, blueprint: AssessmentBlueprint, repetitionId: UUID?, now: Instant,
            nextDueAt: Instant? = null, policy: ReviewPolicy = ReviewPolicy(), id: UUID = UUID.randomUUID(),
        ): ReviewSession = ReviewSession(id, ownerId, blueprint, repetitionId, now, policy, nextDueAt)
    }
}
