package io.github.emiliyav.mindtrace.notes.domain.note

import java.time.Instant
import java.util.UUID

data class NoteVersion(
    val id: UUID,
    val noteId: UUID,
    val number: Int,
    val title: String,
    val content: String,
    val createdAt: Instant,
) {
    init {
        require(number > 0)
        require(title.isNotBlank())
        require(content.isNotBlank())
    }
}
