package io.github.emiliyav.mindtrace.notes.test

import io.github.emiliyav.mindtrace.notes.domain.blueprint.*
import io.github.emiliyav.mindtrace.notes.domain.note.*
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.*

class NotePreparationClaimTest {
    private val now = Instant.parse("2026-12-17T10:00:00Z")

    @Test
    fun editInvalidatesClaimAndOldBlueprintCannotBeAccepted() {
        val note = Note.create(UUID.randomUUID(), "Kafka", "offset", now)
        val version = note.currentVersion
        val attempt = UUID.randomUUID()
        assertTrue(note.claimPreparation(attempt, now, Duration.ofMinutes(1)))
        assertFalse(note.claimPreparation(UUID.randomUUID(), now, Duration.ofMinutes(1)))
        note.edit("Kafka", "partition", now.plusSeconds(1))
        val item = KnowledgeItem(UUID.randomUUID(), "offset", listOf("position"), "position", 1, true, listOf("offset"))
        val blueprint = AssessmentBlueprint(
            UUID.randomUUID(), note.id, version.id, "Kafka",
            listOf(Aspect(UUID.randomUUID(), "Consumer", listOf(item))),
        )
        assertFailsWith<IllegalStateException> { note.acceptBlueprint(blueprint, attempt) }
        assertEquals(PreparationStatus.PENDING, note.preparationStatus)
        assertNull(note.preparationAttemptId)
        assertNull(note.preparationLeaseUntil)
    }
}
