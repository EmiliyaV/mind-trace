package io.github.emiliyav.mindtrace.app.application.notes

import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.assessment.application.port.ReviewRepository
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintPreparer
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintRepository
import io.github.emiliyav.mindtrace.notes.application.port.NoteRepository
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.note.Note
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import io.github.emiliyav.mindtrace.notes.domain.note.PreparationStatus
import io.github.emiliyav.mindtrace.scheduling.application.port.ScheduleRepository
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionSchedule
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.SchedulingPolicy
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CancellationException

class NoteUseCases(
    private val notes: NoteRepository,
    private val blueprints: BlueprintRepository,
    private val reviews: ReviewRepository,
    private val schedules: ScheduleRepository,
    private val users: UserRepository,
    private val tx: TransactionRunner,
    private val preparer: BlueprintPreparer,
    private val enqueue: (PreparationRequested) -> Unit,
    private val clock: Clock = Clock.systemUTC(),
    private val schedulingPolicy: SchedulingPolicy = SchedulingPolicy(),
    private val preparationLease: Duration = Duration.ofMinutes(15),
) {
    init {
        require(!preparationLease.isZero && !preparationLease.isNegative)
    }

    suspend fun create(ownerId: UUID, title: String, content: String): Note = tx.execute {
        if (!users.existsById(ownerId)) throw NotFound("User not found")
        val note = Note.create(ownerId, title, content, clock.instant())
        notes.insert(note)
        notes.insertVersion(note.currentVersion)
        note
    }

    suspend fun get(ownerId: UUID, noteId: UUID): Note = tx.execute { notes.ownedNote(ownerId, noteId) }

    suspend fun list(ownerId: UUID): List<Note> = tx.execute { notes.findByOwner(ownerId) }

    suspend fun versions(ownerId: UUID, noteId: UUID): List<NoteVersion> = tx.execute {
        notes.ownedNote(ownerId, noteId)
        notes.findVersionsByNote(noteId).sortedByDescending { it.number }
    }

    suspend fun version(ownerId: UUID, noteId: UUID, versionId: UUID): NoteVersion = tx.execute {
        notes.ownedNote(ownerId, noteId)
        notes.findVersion(versionId)?.takeIf { it.noteId == noteId } ?: throw NotFound("Version not found")
    }

    suspend fun blueprint(ownerId: UUID, noteId: UUID, versionId: UUID? = null): AssessmentBlueprint = tx.execute {
        val note = notes.ownedNote(ownerId, noteId)
        val requestedVersion = versionId ?: note.currentVersion.id
        val version = notes.findVersion(requestedVersion)?.takeIf { it.noteId == noteId }
            ?: throw NotFound("Version not found")
        blueprints.findByVersionId(version.id)?.takeIf { it.noteId == noteId }
            ?: throw NotFound("Blueprint not found")
    }

    suspend fun edit(ownerId: UUID, noteId: UUID, title: String, content: String): Note = tx.execute {
        val note = notes.ownedNote(ownerId, noteId, lock = true)
        val version = note.edit(title, content, clock.instant())
        notes.insertVersion(version)
        notes.save(note)
        note
    }

    suspend fun delete(ownerId: UUID, noteId: UUID) = tx.execute {
        notes.ownedNote(ownerId, noteId, lock = true)
        schedules.deleteByNoteId(noteId)
        reviews.deleteByNoteId(noteId)
        blueprints.deleteByNoteId(noteId)
        check(notes.deleteById(noteId))
    }

    suspend fun prepare(ownerId: UUID, noteId: UUID): Note = tx.execute {
        val note = notes.ownedNote(ownerId, noteId, lock = true)
        val attemptId = UUID.randomUUID()
        if (note.claimPreparation(attemptId, clock.instant(), preparationLease)) {
            notes.save(note)
            enqueue(PreparationRequested(attemptId, note.id, note.currentVersion.id))
        }
        note
    }

    suspend fun processPreparation(event: PreparationRequested) {
        val version = tx.execute {
            notes.findById(event.noteId)?.takeIf { it.matches(event) }?.currentVersion
        } ?: return

        val outcome = try {
            preparer.prepare(version)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            rejectIfCurrent(event, e)
            return
        }

        try {
            tx.execute {
                val note = notes.lockById(event.noteId)?.takeIf { it.matches(event) } ?: return@execute
                when (outcome) {
                    is PreparationOutcome.Insufficient -> note.rejectPreparation(
                        event.versionId, event.attemptId, true,
                        outcome.reason.ifBlank { "Insufficient material" },
                    )
                    is PreparationOutcome.Ready -> {
                        validateExternalResult { note.acceptBlueprint(outcome.blueprint, event.attemptId) }
                        blueprints.insert(outcome.blueprint)
                        if (schedules.findByNoteId(note.id) == null) {
                            val user = users.findById(note.ownerId) ?: throw NotFound("User not found")
                            val readyOn = clock.instant().atZone(user.timeZone).toLocalDate()
                            schedules.insert(RepetitionSchedule.create(note.id, note.ownerId, readyOn, schedulingPolicy))
                        }
                    }
                }
                notes.save(note)
            }
        } catch (e: InvalidExternalResult) {
            rejectIfCurrent(event, e)
        }
    }

    private suspend fun rejectIfCurrent(event: PreparationRequested, error: Exception) {
        tx.execute {
            val note = notes.lockById(event.noteId)?.takeIf { it.matches(event) } ?: return@execute
            note.rejectPreparation(event.versionId, event.attemptId, false, "Preparation failed")
            notes.save(note)
            logger.warn("Preparation {} failed ({})", event.attemptId, error.javaClass.simpleName)
        }
    }

    private fun Note.matches(event: PreparationRequested): Boolean =
        preparationStatus == PreparationStatus.PREPARING &&
            currentVersion.id == event.versionId &&
            preparationAttemptId == event.attemptId

    private companion object {
        val logger = org.slf4j.LoggerFactory.getLogger(NoteUseCases::class.java)
    }
}
