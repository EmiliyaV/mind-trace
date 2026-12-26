package io.github.emiliyav.mindtrace.app.application

import io.github.emiliyav.mindtrace.notes.application.port.NoteRepository
import io.github.emiliyav.mindtrace.notes.domain.note.Note
import java.util.UUID

class NotFound(message: String) : RuntimeException(message)
class Conflict(message: String) : RuntimeException(message)
class InvalidRequest(message: String) : RuntimeException(message)
class Unauthorized(message: String) : RuntimeException(message)
class ExternalOperationFailed(message: String, cause: Throwable) : RuntimeException(message, cause)
class DuplicateRecord(message: String) : RuntimeException(message)

internal fun NoteRepository.ownedNote(ownerId: UUID, noteId: UUID, lock: Boolean = false): Note {
    val note = if (lock) lockById(noteId) else findById(noteId)
    return note?.takeIf { it.ownerId == ownerId } ?: throw NotFound("Note not found")
}

internal class InvalidExternalResult(cause: Throwable) : RuntimeException("Invalid external result", cause)

internal inline fun <T> validateExternalResult(block: () -> T): T = try {
    block()
} catch (e: IllegalArgumentException) {
    throw InvalidExternalResult(e)
} catch (e: IllegalStateException) {
    throw InvalidExternalResult(e)
}
