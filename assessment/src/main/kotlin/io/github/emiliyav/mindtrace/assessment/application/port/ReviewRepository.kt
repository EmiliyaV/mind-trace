package io.github.emiliyav.mindtrace.assessment.application.port

import io.github.emiliyav.mindtrace.assessment.domain.session.ReviewSession
import java.util.UUID

interface ReviewRepository {
    fun findById(id: UUID): ReviewSession?
    fun findContinuable(noteId: UUID): ReviewSession?
    fun findByNote(noteId: UUID): List<ReviewSession>
    fun findByOwner(ownerId: UUID): List<ReviewSession>
    fun findAll(offset: Int, limit: Int): List<ReviewSession>
    fun existsById(id: UUID): Boolean = findById(id) != null
    fun insert(session: ReviewSession)
    fun save(session: ReviewSession)
    fun deleteById(id: UUID): Boolean
    fun deleteByNoteId(noteId: UUID): Int
}
