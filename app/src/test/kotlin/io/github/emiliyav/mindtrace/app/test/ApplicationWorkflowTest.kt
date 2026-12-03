package io.github.emiliyav.mindtrace.app.test

import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.app.application.assessment.ReviewUseCases
import io.github.emiliyav.mindtrace.app.application.notes.NoteUseCases
import io.github.emiliyav.mindtrace.app.application.notes.PreparationRequested
import io.github.emiliyav.mindtrace.assessment.application.port.*
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.KnowledgeGrade
import io.github.emiliyav.mindtrace.assessment.domain.session.*
import io.github.emiliyav.mindtrace.notes.application.port.*
import io.github.emiliyav.mindtrace.notes.domain.blueprint.*
import io.github.emiliyav.mindtrace.notes.domain.note.*
import io.github.emiliyav.mindtrace.scheduling.application.port.ScheduleRepository
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.*
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import io.github.emiliyav.mindtrace.users.domain.user.User
import java.time.*
import java.util.UUID
import kotlin.coroutines.*
import kotlin.test.*

class ApplicationWorkflowTest {
    private val now = Instant.parse("2026-12-17T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun fullWorkflowUsesShortTransactionsAndDoesNotCompleteReviewTwice() = runImmediate {
        val db = Database()
        val user = User(UUID.randomUUID(), "user@example.com", now, ZoneOffset.UTC)
        db.usersData[user.id] = user
        val events = mutableListOf<PreparationRequested>()
        val noteCases = NoteUseCases(
            db.notes, db.blueprints, db.reviews, db.schedules, db.users, db.tx,
            BlueprintPreparer { version ->
                assertFalse(db.tx.active)
                val item = KnowledgeItem(
                    UUID.randomUUID(), "offset", listOf("position"),
                    "position", 1, true, listOf("position"),
                )
                PreparationOutcome.Ready(
                    AssessmentBlueprint(
                        UUID.randomUUID(), version.noteId, version.id,
                        "Kafka", listOf(Aspect(UUID.randomUUID(), "Consumer", listOf(item))),
                    ),
                )
            },
            { events.add(it) }, clock,
        )
        var malformed = true
        val intelligence = object : AssessmentIntelligence {
            override suspend fun analyze(context: AnalysisContext, answer: Answer): List<KnowledgeObservation> {
                assertFalse(db.tx.active)
                val item = context.blueprint.knowledgeItems.single()
                return listOf(
                    KnowledgeObservation(
                        item.id, MasteryStatus.CORRECT, EvidenceStatus.SUFFICIENT,
                        listOf(if (malformed) "not present in answer" else "position"),
                    ),
                )
            }

            override suspend fun formulateQuestion(context: QuestionContext): Question = error("No question required")

            override suspend fun grade(context: GradingContext): GradingOutcome {
                assertFalse(db.tx.active)
                val item = context.blueprint.knowledgeItems.single()
                return GradingOutcome(
                    listOf(
                        KnowledgeGrade(
                            item.id, 100,
                            context.evidenceAnswers.single().id, "Correct",
                        ),
                    ),
                    "Complete",
                )
            }
        }
        val reviewCases = ReviewUseCases(
            db.notes, db.blueprints, db.reviews, db.schedules, db.users,
            db.tx, intelligence,
            AudioTranscriber { _, _ ->
                assertFalse(db.tx.active)
                "position"
            },
            clock,
        )
        val note = noteCases.create(user.id, "Kafka", "position of offset")
        assertFailsWith<NotFound> { noteCases.get(UUID.randomUUID(), note.id) }
        assertEquals(PreparationStatus.PREPARING, noteCases.prepare(user.id, note.id).preparationStatus)
        val event = events.single()
        noteCases.processPreparation(event)
        noteCases.processPreparation(event)
        val prepared = noteCases.get(user.id, note.id)
        assertTrue(prepared.isReadyForReview())
        val initialSchedule = assertNotNull(db.scheduleData.values.singleOrNull())
        val session = reviewCases.start(user.id, note.id).session
        val answerId = UUID.randomUUID()
        assertFailsWith<ExternalOperationFailed> {
            reviewCases.submitAudio(user.id, note.id, session.id, answerId, byteArrayOf(1), "audio/wav", null)
        }
        val failed = reviewCases.get(user.id, note.id, session.id)
        assertEquals(SessionStatus.FAILED, failed.status)
        assertEquals(answerId, failed.pendingAnswerId)
        assertEquals(0, db.scheduleData.values.single().repetitions.count { it.status == RepetitionStatus.COMPLETED })
        malformed = false
        val completed = reviewCases.resume(user.id, note.id, session.id)
        assertEquals(SessionStatus.COMPLETED, completed.status)
        assertEquals(100.0, completed.result?.score)
        assertEquals(initialSchedule.id, db.scheduleData.values.single().id)
        assertEquals(1, db.scheduleData.values.single().repetitions.count { it.status == RepetitionStatus.COMPLETED })
        reviewCases.submitAnswer(user.id, note.id, session.id, answerId, "position", null)
        assertEquals(1, db.scheduleData.values.single().repetitions.count { it.status == RepetitionStatus.COMPLETED })
        noteCases.delete(user.id, note.id)
        assertTrue(
            db.noteData.isEmpty() &&
                db.versionData.isEmpty() &&
                db.blueprintData.isEmpty() &&
                db.reviewData.isEmpty() &&
                db.scheduleData.isEmpty(),
        )
    }

    private fun <T> runImmediate(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context: CoroutineContext = EmptyCoroutineContext
            override fun resumeWith(value: Result<T>) {
                result = value
            }
        })
        return checkNotNull(result).getOrThrow()
    }

    private class ImmediateTx : TransactionRunner {
        var active = false
            private set
        override suspend fun <T> execute(block: () -> T): T {
            check(!active)
            active = true
            try {
                return block()
            } finally {
                active = false
            }
        }
    }

    private class Database {
        val tx = ImmediateTx()
        val noteData = linkedMapOf<UUID, Note>()
        val versionData = linkedMapOf<UUID, NoteVersion>()
        val blueprintData = linkedMapOf<UUID, AssessmentBlueprint>()
        val reviewData = linkedMapOf<UUID, ReviewSession>()
        val scheduleData = linkedMapOf<UUID, RepetitionSchedule>()
        val usersData = linkedMapOf<UUID, User>()

        private fun Note.copyState() = Note.restore(
            id, ownerId, currentVersion, preparationStatus,
            blueprintId, preparationMessage, preparationAttemptId, preparationLeaseUntil,
        )

        private fun ReviewSession.copyState() = ReviewSession.restore(snapshot())

        private fun RepetitionSchedule.copyState() = RepetitionSchedule.restore(id, noteId, ownerId, policy, repetitions)

        val notes: NoteRepository = object : NoteRepository {
            override fun findById(id: UUID) = noteData[id]?.copyState()
            override fun lockById(id: UUID): Note? {
                check(tx.active)
                return findById(id)
            }
            override fun findByOwner(ownerId: UUID) = noteData.values.filter { it.ownerId == ownerId }.map { it.copyState() }
            override fun findAll(offset: Int, limit: Int) = noteData.values.drop(offset).take(limit).map { it.copyState() }
            override fun findVersion(id: UUID) = versionData[id]
            override fun findVersionsByNote(noteId: UUID) = versionData.values.filter { it.noteId == noteId }
            override fun insert(note: Note) {
                check(tx.active)
                check(noteData.putIfAbsent(note.id, note.copyState()) == null)
            }
            override fun save(note: Note) {
                check(tx.active)
                noteData[note.id] = note.copyState()
            }
            override fun insertVersion(version: NoteVersion) {
                check(tx.active)
                check(versionData.putIfAbsent(version.id, version) == null)
            }
            override fun deleteById(id: UUID): Boolean {
                check(tx.active)
                versionData.values.removeIf { it.noteId == id }
                return noteData.remove(id) != null
            }
        }

        val blueprints: BlueprintRepository = object : BlueprintRepository {
            override fun findById(id: UUID) = blueprintData[id]
            override fun findByVersionId(versionId: UUID) = blueprintData.values.firstOrNull { it.noteVersionId == versionId }
            override fun findByNoteId(noteId: UUID) = blueprintData.values.filter { it.noteId == noteId }
            override fun findAll(offset: Int, limit: Int) = blueprintData.values.drop(offset).take(limit)
            override fun insert(blueprint: AssessmentBlueprint) {
                check(tx.active)
                check(blueprintData.putIfAbsent(blueprint.id, blueprint) == null)
            }
            override fun deleteById(id: UUID) = blueprintData.remove(id) != null
            override fun deleteByNoteId(noteId: UUID): Int {
                check(tx.active)
                val ids = findByNoteId(noteId).map { it.id }
                ids.forEach { blueprintData.remove(it) }
                return ids.size
            }
        }

        val reviews: ReviewRepository = object : ReviewRepository {
            override fun findById(id: UUID) = reviewData[id]?.copyState()
            override fun findContinuable(noteId: UUID) = reviewData.values.firstOrNull { it.noteId == noteId && !it.isClosed }?.copyState()
            override fun findByNote(noteId: UUID) = reviewData.values.filter { it.noteId == noteId }.map { it.copyState() }
            override fun findByOwner(ownerId: UUID) = reviewData.values.filter { it.ownerId == ownerId }.map { it.copyState() }
            override fun findAll(offset: Int, limit: Int) = reviewData.values.drop(offset).take(limit).map { it.copyState() }
            override fun insert(session: ReviewSession) {
                check(tx.active)
                check(reviewData.putIfAbsent(session.id, session.copyState()) == null)
            }
            override fun save(session: ReviewSession) {
                check(tx.active)
                reviewData[session.id] = session.copyState()
            }
            override fun deleteById(id: UUID) = reviewData.remove(id) != null
            override fun deleteByNoteId(noteId: UUID): Int {
                check(tx.active)
                val ids = findByNote(noteId).map { it.id }
                ids.forEach { reviewData.remove(it) }
                return ids.size
            }
        }

        val schedules: ScheduleRepository = object : ScheduleRepository {
            override fun findById(id: UUID) = scheduleData[id]?.copyState()
            override fun findByNoteId(noteId: UUID) = scheduleData.values.firstOrNull { it.noteId == noteId }?.copyState()
            override fun findByOwner(ownerId: UUID) = scheduleData.values.filter { it.ownerId == ownerId }.map { it.copyState() }
            override fun findAll(offset: Int, limit: Int) = scheduleData.values.drop(offset).take(limit).map { it.copyState() }
            override fun insert(schedule: RepetitionSchedule) {
                check(tx.active)
                check(scheduleData.putIfAbsent(schedule.id, schedule.copyState()) == null)
            }
            override fun save(schedule: RepetitionSchedule) {
                check(tx.active)
                scheduleData[schedule.id] = schedule.copyState()
            }
            override fun deleteById(id: UUID) = scheduleData.remove(id) != null
            override fun deleteByNoteId(noteId: UUID): Boolean {
                check(tx.active)
                return findByNoteId(noteId)?.let { deleteById(it.id) } ?: false
            }
        }

        val users: UserRepository = object : UserRepository {
            override fun findById(id: UUID) = usersData[id]
            override fun lockById(id: UUID): User? {
                check(tx.active)
                return findById(id)
            }
            override fun findByEmail(email: String) = usersData.values.firstOrNull { it.email == email }
            override fun findAll(offset: Int, limit: Int) = usersData.values.drop(offset).take(limit)
            override fun insert(user: User) {
                check(tx.active)
                check(usersData.putIfAbsent(user.id, user) == null)
            }
            override fun save(user: User) {
                check(tx.active)
                usersData[user.id] = user
            }
            override fun deleteById(id: UUID) = usersData.remove(id) != null
        }
    }
}
