package io.github.emiliyav.mindtrace.app.application.assessment

import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.assessment.application.port.*
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.ScoringPolicy
import io.github.emiliyav.mindtrace.assessment.domain.session.*
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintRepository
import io.github.emiliyav.mindtrace.notes.application.port.NoteRepository
import io.github.emiliyav.mindtrace.notes.domain.note.Note
import io.github.emiliyav.mindtrace.scheduling.application.port.ScheduleRepository
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionStatus
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CancellationException

class ReviewUseCases(
    private val notes: NoteRepository,
    private val blueprints: BlueprintRepository,
    private val reviews: ReviewRepository,
    private val schedules: ScheduleRepository,
    private val users: UserRepository,
    private val tx: TransactionRunner,
    private val intelligence: AssessmentIntelligence,
    private val transcriber: AudioTranscriber,
    private val clock: Clock = Clock.systemUTC(),
    private val policy: ReviewPolicy = ReviewPolicy(),
    private val scoring: ScoringPolicy = ScoringPolicy(),
    private val operationLease: Duration = Duration.ofMinutes(5),
    private val maxAudioBytes: Int = 20 * 1024 * 1024,
) {
    init {
        require(!operationLease.isZero && !operationLease.isNegative)
        require(maxAudioBytes > 0)
    }

    suspend fun start(ownerId: UUID, noteId: UUID, restart: Boolean = false): StartReviewResult = tx.execute {
        val note = notes.ownedNote(ownerId, noteId, lock = true)
        val now = clock.instant()
        val existing = reviews.findContinuable(noteId)
        check(existing == null || existing.ownerId == ownerId && existing.noteId == noteId)
        if (existing != null && !existing.isClosed && !existing.isExpired(now) && !restart) {
            return@execute StartReviewResult.Existing(existing)
        }
        if (!note.isReadyForReview()) throw Conflict("Note is not ready for review")
        val blueprint = blueprints.findById(requireNotNull(note.blueprintId)) ?: throw Conflict("Blueprint missing")
        check(blueprint.noteId == noteId && blueprint.noteVersionId == note.currentVersion.id)
        val schedule = schedules.findByNoteId(noteId) ?: throw Conflict("Schedule missing")
        check(schedule.ownerId == ownerId)
        val user = users.findById(ownerId) ?: throw NotFound("User not found")
        val target = schedule.nextRepetition()
        val nextDueAt = schedule.repetitions.asSequence()
            .filter { it.status == RepetitionStatus.PLANNED && it.id != target?.id }
            .map { it.dueDate.atStartOfDay(user.timeZone).toInstant() }
            .filter { it.isAfter(now) }
            .minOrNull()
        if (existing != null && !existing.isClosed) {
            if (!existing.isExpired(now) &&
                (
                    existing.status == SessionStatus.EVALUATING ||
                        existing.previousStatus == SessionStatus.EVALUATING
                    )
            ) {
                throw Conflict("Finish or retry the pending evaluation before restarting")
            }
            existing.abandon(if (existing.isExpired(now)) ClosureReason.EXPIRED else ClosureReason.RESTARTED, now)
            reviews.save(existing)
        }
        val session = ReviewSession.create(ownerId, blueprint, target?.id, now, nextDueAt, policy)
        session.begin(now)
        reviews.insert(session)
        StartReviewResult.Started(session)
    }

    suspend fun get(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession = tx.execute {
        notes.ownedNote(ownerId, noteId, lock = true)
        load(ownerId, noteId, sessionId).also { expire(it, clock.instant()) }
    }

    suspend fun history(ownerId: UUID, noteId: UUID): List<ReviewSession> = tx.execute {
        notes.ownedNote(ownerId, noteId)
        reviews.findByNote(noteId).sortedByDescending { it.createdAt }
    }

    suspend fun submitAnswer(
        ownerId: UUID, noteId: UUID, sessionId: UUID, answerId: UUID,
        text: String, questionId: UUID?,
    ): ReviewSession {
        val session = tx.execute {
            notes.ownedNote(ownerId, noteId, lock = true)
            val current = load(ownerId, noteId, sessionId)
            val now = clock.instant()
            val existing = current.answers.find { it.id == answerId }
            if (existing != null) {
                if (existing.text != text || existing.questionId != questionId) throw Conflict("Answer ID already used")
                expire(current, now)
                return@execute current
            }
            if (expire(current, now) || current.isClosed) return@execute current
            requireExpectedAnswer(current, questionId)
            if (text.isBlank()) throw InvalidRequest("Answer must not be blank")
            current.submitAnswer(answerId, text, questionId, now)
            reviews.save(current)
            current
        }
        if (session.isClosed) {
            if (session.answers.none { it.id == answerId }) throw Conflict("Review is closed")
            return session
        }
        return advance(ownerId, noteId, sessionId)
    }

    suspend fun submitAudio(
        ownerId: UUID, noteId: UUID, sessionId: UUID, answerId: UUID,
        audio: ByteArray, contentType: String, questionId: UUID?,
    ): ReviewSession {
        if (audio.isEmpty() || audio.size > maxAudioBytes) throw InvalidRequest("Invalid audio size")
        if (!contentType.substringBefore(';').trim().startsWith("audio/", ignoreCase = true)) {
            throw InvalidRequest("Expected an audio content type")
        }
        val alreadyHandled = tx.execute {
            notes.ownedNote(ownerId, noteId, lock = true)
            val current = load(ownerId, noteId, sessionId)
            val existing = current.answers.firstOrNull { it.id == answerId }
            if (existing != null && existing.questionId != questionId) throw Conflict("Answer ID already used")
            val closed = expire(current, clock.instant()) || current.isClosed
            if (closed && existing == null) throw Conflict("Review is closed")
            if (existing != null) return@execute true
            requireExpectedAnswer(current, questionId)
            false
        }
        if (alreadyHandled) return advance(ownerId, noteId, sessionId)
        val text = try {
            transcriber.transcribe(audio, contentType).also {
                require(it.isNotBlank() && it.length <= 30_000) { "Invalid transcription length" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ExternalOperationFailed("Transcription failed; retry the audio", e)
        }
        return submitAnswer(ownerId, noteId, sessionId, answerId, text, questionId)
    }

    suspend fun resume(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession {
        val session = tx.execute {
            notes.ownedNote(ownerId, noteId, lock = true)
            val current = load(ownerId, noteId, sessionId)
            val now = clock.instant()
            if (expire(current, now) || current.isClosed) return@execute current
            when (current.status) {
                SessionStatus.INCOMPLETE -> {
                    if (!current.canContinueIncomplete) throw Conflict("Continuation limit reached")
                    current.resumeIncomplete(now)
                    reviews.save(current)
                }
                SessionStatus.INTERRUPTED, SessionStatus.FAILED -> {
                    current.resume(now)
                    reviews.save(current)
                }
                else -> Unit
            }
            current
        }
        if (session.isClosed) return session
        return advance(ownerId, noteId, sessionId)
    }

    suspend fun interrupt(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession = tx.execute {
        notes.ownedNote(ownerId, noteId, lock = true)
        val current = load(ownerId, noteId, sessionId)
        val now = clock.instant()
        if (!expire(current, now) &&
            !current.isClosed &&
            current.status in setOf(
                SessionStatus.FREE_RECALL, SessionStatus.ANALYZING, SessionStatus.QUESTIONING, SessionStatus.EVALUATING,
            )
        ) {
            current.interrupt(now)
            reviews.save(current)
        }
        current
    }

    suspend fun stop(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession = tx.execute {
        notes.ownedNote(ownerId, noteId, lock = true)
        val current = load(ownerId, noteId, sessionId)
        val now = clock.instant()
        if (!expire(current, now) && !current.isClosed) {
            current.abandon(ClosureReason.USER_STOPPED, now)
            reviews.save(current)
        }
        current
    }

    suspend fun preliminaryFeedback(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession {
        val work = claim(ownerId, noteId, sessionId, preliminary = true)
            ?: return get(ownerId, noteId, sessionId)
        return perform(work, { intelligence.grade(gradingContext(work.session)) }) { session, _, now, grade ->
            validateExternalResult { session.recordPreliminary(grade.grades, grade.explanation, now, scoring) }
        }
    }

    suspend fun advance(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession {
        val first = claim(ownerId, noteId, sessionId) ?: return get(ownerId, noteId, sessionId)
        val updated = executeWork(first)
        if (first.stage != SessionStatus.ANALYZING || updated.status !in setOf(SessionStatus.QUESTIONING, SessionStatus.EVALUATING)) {
            return updated
        }
        val next = claim(ownerId, noteId, sessionId) ?: return get(ownerId, noteId, sessionId)
        return executeWork(next)
    }

    private suspend fun executeWork(work: Work): ReviewSession {
        val current = work.session
        return when (work.stage) {
            SessionStatus.ANALYZING -> {
                val answer = current.answers.first { it.id == current.pendingAnswerId }
                val context = AnalysisContext(
                    current.blueprint, current.knowledgeProgress,
                    current.questions.firstOrNull { it.id == answer.questionId },
                )
                perform(work, { intelligence.analyze(context, answer) }) { session, _, now, observations ->
                    validateExternalResult { session.applyAnalysis(answer.id, observations, now) }
                }
            }
            SessionStatus.QUESTIONING -> {
                val target = checkNotNull(current.nextTarget())
                val progress = current.knowledgeProgress.getValue(target.id)
                val evidenceIds = progress.evidence.map { it.answerId }.toSet()
                val context = QuestionContext(
                    current.blueprint.topic, target, progress,
                    current.questions.filter { it.knowledgeId == target.id },
                    current.answers.filter { it.id in evidenceIds },
                )
                perform(work, { intelligence.formulateQuestion(context) }) { session, _, now, question ->
                    validateExternalResult { session.ask(question, now) }
                }
            }
            SessionStatus.EVALUATING -> perform(work, { intelligence.grade(gradingContext(current)) }) { session, note, now, grade ->
                val result = validateExternalResult { session.complete(grade.grades, grade.explanation, now, scoring) }
                if (session.repetitionId != null && session.noteVersionId == note.currentVersion.id) {
                    val schedule = schedules.findByNoteId(note.id) ?: throw Conflict("Schedule missing")
                    check(schedule.ownerId == session.ownerId)
                    val user = users.findById(session.ownerId) ?: throw NotFound("User not found")
                    val completedOn = now.atZone(user.timeZone).toLocalDate()
                    schedule.completeRepetition(requireNotNull(session.repetitionId), session.id, completedOn, result.score)
                    schedules.save(schedule)
                }
            }
            else -> error("Unexpected operation stage")
        }
    }

    private suspend fun claim(ownerId: UUID, noteId: UUID, sessionId: UUID, preliminary: Boolean = false): Work? = tx.execute {
        notes.ownedNote(ownerId, noteId, lock = true)
        val session = load(ownerId, noteId, sessionId)
        val now = clock.instant()
        if (expire(session, now) || session.isClosed) return@execute null
        if (preliminary) {
            if (session.status != SessionStatus.INCOMPLETE) throw Conflict("Review is not incomplete")
            if (session.result != null) return@execute null
        } else {
            when (session.status) {
                SessionStatus.ANALYZING, SessionStatus.EVALUATING -> Unit
                SessionStatus.QUESTIONING -> if (session.nextTarget() == null) return@execute null
                else -> return@execute null
            }
        }
        val token = UUID.randomUUID()
        if (!session.claimOperation(token, now, operationLease)) return@execute null
        reviews.save(session)
        Work(ReviewSession.restore(session.snapshot()), token, session.status)
    }

    private suspend fun <T> perform(
        work: Work, external: suspend () -> T,
        apply: (ReviewSession, Note, Instant, T) -> Unit,
    ): ReviewSession {
        val value = try {
            external()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failCurrent(work, e)
        }
        try {
            return tx.execute {
                val snapshot = work.session
                val note = notes.ownedNote(snapshot.ownerId, snapshot.noteId, lock = true)
                val current = load(snapshot.ownerId, snapshot.noteId, snapshot.id)
                val now = clock.instant()
                if (expire(current, now) || !matches(current, work)) return@execute current
                apply(current, note, now, value)
                current.releaseOperation(work.token)
                reviews.save(current)
                current
            }
        } catch (e: InvalidExternalResult) {
            return failCurrent(work, e)
        }
    }

    private suspend fun failCurrent(work: Work, error: Exception): ReviewSession {
        val snapshot = work.session
        val changed = tx.execute {
            notes.ownedNote(snapshot.ownerId, snapshot.noteId, lock = true)
            val current = load(snapshot.ownerId, snapshot.noteId, snapshot.id)
            val now = clock.instant()
            if (expire(current, now) || !matches(current, work)) return@execute false
            if (current.status == SessionStatus.INCOMPLETE) current.releaseOperation(work.token) else current.fail(now)
            reviews.save(current)
            true
        }
        if (changed) throw ExternalOperationFailed("Assessment operation failed", error)
        return get(snapshot.ownerId, snapshot.noteId, snapshot.id)
    }

    private fun expire(session: ReviewSession, now: Instant): Boolean {
        if (session.isClosed || !session.isExpired(now)) return false
        session.abandon(ClosureReason.EXPIRED, now)
        reviews.save(session)
        return true
    }

    private fun load(ownerId: UUID, noteId: UUID, sessionId: UUID): ReviewSession =
        reviews.findById(sessionId)?.takeIf { it.ownerId == ownerId && it.noteId == noteId }
            ?: throw NotFound("Review not found")

    private fun requireExpectedAnswer(session: ReviewSession, questionId: UUID?) {
        when (session.status) {
            SessionStatus.FREE_RECALL -> if (questionId != null) throw Conflict("Expected free recall")
            SessionStatus.QUESTIONING -> {
                val question = session.questions.lastOrNull()?.takeUnless { q ->
                    session.answers.any { it.questionId == q.id }
                }
                if (question == null || questionId != question.id) throw Conflict("No matching pending question")
            }
            else -> throw Conflict("Review does not accept answers in this state")
        }
    }

    private fun gradingContext(session: ReviewSession): GradingContext {
        val ids = session.knowledgeProgress.values.flatMap { it.evidence }.map { it.answerId }.toSet()
        return GradingContext(session.blueprint, session.knowledgeProgress, session.answers.filter { it.id in ids })
    }

    private fun matches(current: ReviewSession, work: Work): Boolean =
        current.status == work.stage && current.operationId == work.token

    private data class Work(val session: ReviewSession, val token: UUID, val stage: SessionStatus)
}
