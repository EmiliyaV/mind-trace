package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import com.fasterxml.jackson.module.kotlin.readValue
import io.github.emiliyav.mindtrace.assessment.application.port.ReviewRepository
import io.github.emiliyav.mindtrace.assessment.domain.session.ReviewSession
import io.github.emiliyav.mindtrace.assessment.domain.session.SessionStatus
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintRepository
import java.sql.ResultSet
import java.util.UUID

class JdbcReviewRepository(private val tx: JdbcTransactionRunner, private val blueprints: BlueprintRepository) : ReviewRepository {
    private fun read(row: ResultSet): ReviewSession {
        val state = json.readValue<StoredReviewState>(row.getString("state"))
        val blueprint = checkNotNull(blueprints.findById(row.uuid("blueprint_id")))
        return state.domain(
            row.uuid("id"), row.uuid("owner_id"), blueprint,
            row.uuidOrNull("repetition_id"), row.instant("created_at"), SessionStatus.valueOf(row.getString("status")),
        )
    }

    override fun findById(id: UUID) = tx.connection().one("SELECT * FROM review_sessions WHERE id = ?", id, map = ::read)
    override fun findContinuable(noteId: UUID) = tx.connection().one(
        "SELECT * FROM review_sessions WHERE note_id = ? AND status NOT IN ('COMPLETED','ABANDONED')", noteId, map = ::read,
    )
    override fun findByNote(noteId: UUID) = tx.connection().query(
        "SELECT * FROM review_sessions WHERE note_id = ? ORDER BY created_at DESC, id", noteId, map = ::read,
    )
    override fun findByOwner(ownerId: UUID) = tx.connection().query(
        "SELECT * FROM review_sessions WHERE owner_id = ? ORDER BY created_at DESC, id", ownerId, map = ::read,
    )
    override fun findAll(offset: Int, limit: Int): List<ReviewSession> {
        page(offset, limit)
        return tx.connection().query("SELECT * FROM review_sessions ORDER BY id LIMIT ? OFFSET ?", limit, offset, map = ::read)
    }

    override fun insert(session: ReviewSession) {
        check(
            tx.connection().write(
                """INSERT INTO review_sessions(id,owner_id,note_id,blueprint_id,repetition_id,created_at,status,state)
            VALUES (?,?,?,?,?,?,?,CAST(? AS jsonb))""",
                session.id, session.ownerId, session.noteId, session.blueprint.id, session.repetitionId, session.createdAt,
                session.status, json.writeValueAsString(StoredReviewState.from(session)),
            ) == 1,
        )
    }

    override fun save(session: ReviewSession) {
        check(
            tx.connection().write(
                """UPDATE review_sessions SET status=?,state=CAST(? AS jsonb) WHERE id=? AND note_id=?""",
                session.status, json.writeValueAsString(StoredReviewState.from(session)), session.id, session.noteId,
            ) == 1,
        )
    }

    override fun deleteById(id: UUID) = tx.connection().write("DELETE FROM review_sessions WHERE id = ?", id) == 1
    override fun deleteByNoteId(noteId: UUID) = tx.connection().write("DELETE FROM review_sessions WHERE note_id = ?", noteId)
}
