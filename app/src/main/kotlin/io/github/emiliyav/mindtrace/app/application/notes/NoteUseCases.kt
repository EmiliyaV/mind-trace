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
    private val clock: Clock = Clock.systemUTC(),
    private val schedulingPolicy: SchedulingPolicy = SchedulingPolicy(),
    private val preparationLease: Duration = Duration.ofMinutes(5)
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

    suspend fun prepare(ownerId: UUID, noteId: UUID): Note {
        val work = tx.execute {
            val note = notes.ownedNote(ownerId, noteId, lock = true)
            val attemptId = UUID.randomUUID()
            if (!note.claimPreparation(attemptId, clock.instant(), preparationLease)) return@execute null
            notes.save(note)
            PreparationWork(note.currentVersion, attemptId)
        } ?: return get(ownerId, noteId)

        val outcome = try {
            preparer.prepare(work.version)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return rejectIfCurrent(ownerId, noteId, work, e)
        }

        try {
            return tx.execute {
                val note = notes.ownedNote(ownerId, noteId, lock = true)
                if (!note.matches(work)) return@execute note
                when (outcome) {
                    is PreparationOutcome.Insufficient -> note.rejectPreparation(
                        work.version.id, work.attemptId, true,
                        outcome.reason.ifBlank { "Insufficient material" }
                    )
                    is PreparationOutcome.Ready -> {
                        validateExternalResult { note.acceptBlueprint(outcome.blueprint, work.attemptId) }
                        blueprints.insert(outcome.blueprint)
                        if (schedules.findByNoteId(note.id) == null) {
                            val user = users.findById(ownerId) ?: throw NotFound("User not found")
                            val readyOn = clock.instant().atZone(user.timeZone).toLocalDate()
                            schedules.insert(RepetitionSchedule.create(note.id, ownerId, readyOn, schedulingPolicy))
                        }
                    }
                }
                notes.save(note)
                note
            }
        } catch (e: InvalidExternalResult) {
            return rejectIfCurrent(ownerId, noteId, work, e)
        }
    }

    private suspend fun rejectIfCurrent(ownerId: UUID, noteId: UUID, work: PreparationWork, error: Exception): Note {
        val changed = tx.execute {
            val note = notes.ownedNote(ownerId, noteId, lock = true)
            if (!note.matches(work)) return@execute false
            note.rejectPreparation(work.version.id, work.attemptId, false, "Preparation failed")
            notes.save(note)
            true
        }
        if (changed) throw ExternalOperationFailed("Preparation failed", error)
        return get(ownerId, noteId)
    }

    private data class PreparationWork(val version: NoteVersion, val attemptId: UUID)

    private fun Note.matches(work: PreparationWork): Boolean =
        preparationStatus == PreparationStatus.PREPARING && currentVersion.id == work.version.id &&
            preparationAttemptId == work.attemptId
}
