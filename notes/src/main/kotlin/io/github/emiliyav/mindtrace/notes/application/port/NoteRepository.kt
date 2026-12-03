package io.github.emiliyav.mindtrace.notes.application.port

import io.github.emiliyav.mindtrace.notes.domain.note.Note
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import java.util.UUID

interface NoteRepository {
    fun findById(id: UUID): Note?
    fun lockById(id: UUID): Note?
    fun findByOwner(ownerId: UUID): List<Note>
    fun findAll(offset: Int, limit: Int): List<Note>
    fun existsById(id: UUID): Boolean = findById(id) != null
    fun findVersion(id: UUID): NoteVersion?
    fun findVersionsByNote(noteId: UUID): List<NoteVersion>
    fun insert(note: Note)
    fun save(note: Note)
    fun insertVersion(version: NoteVersion)
    fun deleteById(id: UUID): Boolean
}
