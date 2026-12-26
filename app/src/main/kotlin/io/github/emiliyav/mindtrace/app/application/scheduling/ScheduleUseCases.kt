package io.github.emiliyav.mindtrace.app.application.scheduling

import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.assessment.application.port.ReviewRepository
import io.github.emiliyav.mindtrace.notes.application.port.NoteRepository
import io.github.emiliyav.mindtrace.scheduling.application.port.ScheduleRepository
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.Repetition
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionSchedule
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionStatus
import io.github.emiliyav.mindtrace.users.application.port.UserRepository
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class DueReview(
    val noteId: UUID,
    val repetition: Repetition,
    val continuableSessionId: UUID?,
    val overdueDays: Long,
    val readyForReview: Boolean,
)

class ScheduleUseCases(
    private val notes: NoteRepository,
    private val schedules: ScheduleRepository,
    private val reviews: ReviewRepository,
    private val users: UserRepository,
    private val tx: TransactionRunner,
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun get(ownerId: UUID, noteId: UUID): RepetitionSchedule = tx.execute {
        notes.ownedNote(ownerId, noteId)
        schedules.findByNoteId(noteId) ?: throw NotFound("Schedule not found")
    }

    suspend fun list(ownerId: UUID): List<RepetitionSchedule> = tx.execute { schedules.findByOwner(ownerId) }

    suspend fun history(ownerId: UUID, noteId: UUID): List<Repetition> = tx.execute {
        notes.ownedNote(ownerId, noteId)
        val schedule = schedules.findByNoteId(noteId) ?: throw NotFound("Schedule not found")
        schedule.repetitions.filter { it.status == RepetitionStatus.COMPLETED }
            .sortedByDescending { it.completedOn }
    }

    suspend fun planned(ownerId: UUID, from: LocalDate, through: LocalDate): List<DueReview> = tx.execute {
        require(!through.isBefore(from))
        val user = users.findById(ownerId) ?: throw NotFound("User not found")
        val now = clock.instant()
        val today = now.atZone(user.timeZone).toLocalDate()
        schedules.findByOwner(ownerId).flatMap { schedule ->
            val note = notes.findById(schedule.noteId)?.takeIf { it.ownerId == ownerId } ?: return@flatMap emptyList()
            val session = reviews.findContinuable(schedule.noteId)?.takeUnless { it.isClosed || it.isExpired(now) }
            schedule.repetitions.filter {
                it.status == RepetitionStatus.PLANNED && !it.dueDate.isBefore(from) && !it.dueDate.isAfter(through)
            }.map { repetition ->
                DueReview(
                    note.id, repetition, session?.takeIf { it.repetitionId == repetition.id }?.id,
                    ChronoUnit.DAYS.between(repetition.dueDate, today).coerceAtLeast(0), note.isReadyForReview(),
                )
            }
        }.sortedBy { it.repetition.dueDate }
    }

    suspend fun due(ownerId: UUID): List<DueReview> = tx.execute {
        val user = users.findById(ownerId) ?: throw NotFound("User not found")
        val now = clock.instant()
        val today = now.atZone(user.timeZone).toLocalDate()
        schedules.findByOwner(ownerId).mapNotNull { schedule ->
            val next = schedule.nextRepetition() ?: return@mapNotNull null
            if (next.dueDate.isAfter(today)) return@mapNotNull null
            val note = notes.findById(schedule.noteId)?.takeIf { it.ownerId == ownerId } ?: return@mapNotNull null
            val session = reviews.findContinuable(note.id)?.takeUnless { it.isClosed || it.isExpired(now) }
            DueReview(
                note.id, next, session?.takeIf { it.repetitionId == next.id }?.id,
                ChronoUnit.DAYS.between(next.dueDate, today).coerceAtLeast(0), note.isReadyForReview(),
            )
        }.sortedBy { it.repetition.dueDate }
    }
}
