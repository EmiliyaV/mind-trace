package io.github.emiliyav.mindtrace.scheduling.application.port

import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionSchedule
import java.util.UUID

interface ScheduleRepository {
    fun findById(id: UUID): RepetitionSchedule?
    fun findByNoteId(noteId: UUID): RepetitionSchedule?
    fun findByOwner(ownerId: UUID): List<RepetitionSchedule>
    fun findAll(offset: Int, limit: Int): List<RepetitionSchedule>
    fun existsById(id: UUID): Boolean = findById(id) != null
    fun insert(schedule: RepetitionSchedule)
    fun save(schedule: RepetitionSchedule)
    fun deleteById(id: UUID): Boolean
    fun deleteByNoteId(noteId: UUID): Boolean
}
