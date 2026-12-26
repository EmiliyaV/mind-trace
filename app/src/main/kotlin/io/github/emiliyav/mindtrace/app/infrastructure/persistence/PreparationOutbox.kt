package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import io.github.emiliyav.mindtrace.app.application.notes.PreparationRequested
import java.util.UUID

class PreparationOutbox(private val tx: JdbcTransactionRunner) {
    fun enqueue(event: PreparationRequested) {
        tx.connection().prepareStatement(
            "INSERT INTO preparation_outbox (attempt_id, note_id, version_id) VALUES (?, ?, ?)",
        ).use {
            it.setObject(1, event.attemptId)
            it.setObject(2, event.noteId)
            it.setObject(3, event.versionId)
            it.executeUpdate()
        }
    }

    suspend fun pending(): List<PreparationRequested> = tx.execute {
        tx.connection().prepareStatement(
            "SELECT attempt_id, note_id, version_id FROM preparation_outbox ORDER BY created_at, attempt_id LIMIT 20",
        ).use { statement ->
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) {
                        add(
                            PreparationRequested(rows.uuid("attempt_id"), rows.uuid("note_id"), rows.uuid("version_id")),
                        )
                    }
                }
            }
        }
    }

    suspend fun published(attemptId: UUID) = tx.execute {
        tx.connection().prepareStatement("DELETE FROM preparation_outbox WHERE attempt_id = ?").use {
            it.setObject(1, attemptId)
            it.executeUpdate()
        }
    }
}
