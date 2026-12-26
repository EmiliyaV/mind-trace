package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import com.fasterxml.jackson.module.kotlin.readValue
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintRepository
import io.github.emiliyav.mindtrace.notes.application.port.NoteRepository
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.note.Note
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import io.github.emiliyav.mindtrace.notes.domain.note.PreparationStatus
import java.sql.ResultSet
import java.util.UUID

class JdbcNoteRepository(private val tx: JdbcTransactionRunner) : NoteRepository {
    private val select = """SELECT n.*, v.version_number, v.title, v.content, v.created_at
        FROM notes n JOIN note_versions v ON v.id = n.current_version_id"""

    private fun read(row: ResultSet): Note = Note.restore(
        row.uuid("id"), row.uuid("owner_id"),
        NoteVersion(
            row.uuid("current_version_id"), row.uuid("id"), row.getInt("version_number"),
            row.getString("title"), row.getString("content"), row.instant("created_at"),
        ),
        PreparationStatus.valueOf(row.getString("preparation_status")), row.uuidOrNull("blueprint_id"),
        row.getString("preparation_message"), row.uuidOrNull("preparation_attempt_id"), row.instantOrNull("preparation_lease_until"),
    )

    private fun readVersion(row: ResultSet) = NoteVersion(
        row.uuid("id"), row.uuid("note_id"),
        row.getInt("version_number"), row.getString("title"), row.getString("content"), row.instant("created_at"),
    )

    override fun findById(id: UUID) = tx.connection().one("$select WHERE n.id = ?", id, map = ::read)

    override fun lockById(id: UUID): Note? {
        val locked = tx.connection().one("SELECT id FROM notes WHERE id = ? FOR UPDATE", id) { it.uuid("id") } ?: return null
        return findById(locked)
    }

    override fun findByOwner(ownerId: UUID) =
        tx.connection().query("$select WHERE n.owner_id = ? ORDER BY v.created_at DESC, n.id", ownerId, map = ::read)

    override fun findAll(offset: Int, limit: Int): List<Note> {
        page(offset, limit)
        return tx.connection().query("$select ORDER BY n.id LIMIT ? OFFSET ?", limit, offset, map = ::read)
    }

    override fun findVersion(id: UUID) = tx.connection().one("SELECT * FROM note_versions WHERE id = ?", id, map = ::readVersion)
    override fun findVersionsByNote(noteId: UUID) = tx.connection().query(
        "SELECT * FROM note_versions WHERE note_id = ? ORDER BY version_number DESC", noteId, map = ::readVersion,
    )

    override fun insert(note: Note) {
        check(
            tx.connection().write(
                """INSERT INTO notes(id,owner_id,current_version_id,preparation_status,blueprint_id,
            preparation_message,preparation_attempt_id,preparation_lease_until) VALUES (?,?,?,?,?,?,?,?)""",
                note.id, note.ownerId, note.currentVersion.id, note.preparationStatus, note.blueprintId,
                note.preparationMessage, note.preparationAttemptId, note.preparationLeaseUntil,
            ) == 1,
        )
    }

    override fun save(note: Note) {
        check(
            tx.connection().write(
                """UPDATE notes SET current_version_id=?,preparation_status=?,blueprint_id=?,
            preparation_message=?,preparation_attempt_id=?,preparation_lease_until=? WHERE id=? AND owner_id=?""",
                note.currentVersion.id, note.preparationStatus, note.blueprintId, note.preparationMessage,
                note.preparationAttemptId, note.preparationLeaseUntil, note.id, note.ownerId,
            ) == 1,
        )
    }

    override fun insertVersion(version: NoteVersion) {
        check(
            tx.connection().write(
                """INSERT INTO note_versions(id,note_id,version_number,title,content,created_at)
            VALUES (?,?,?,?,?,?)""",
                version.id, version.noteId, version.number, version.title, version.content, version.createdAt,
            ) == 1,
        )
    }

    override fun deleteById(id: UUID) = tx.connection().write("DELETE FROM notes WHERE id = ?", id) == 1
}

class JdbcBlueprintRepository(private val tx: JdbcTransactionRunner) : BlueprintRepository {
    private fun read(row: ResultSet): AssessmentBlueprint {
        val aspects = json.readValue<List<StoredAspect>>(row.getString("aspects"))
        return AssessmentBlueprint(
            row.uuid("id"), row.uuid("note_id"), row.uuid("note_version_id"),
            row.getString("topic"), aspects.map { it.domain() },
        )
    }

    override fun findById(id: UUID) = tx.connection().one("SELECT * FROM assessment_blueprints WHERE id = ?", id, map = ::read)
    override fun findByVersionId(versionId: UUID) = tx.connection().one(
        "SELECT * FROM assessment_blueprints WHERE note_version_id = ?", versionId, map = ::read,
    )
    override fun findByNoteId(noteId: UUID) = tx.connection().query(
        "SELECT * FROM assessment_blueprints WHERE note_id = ? ORDER BY id", noteId, map = ::read,
    )

    override fun findAll(offset: Int, limit: Int): List<AssessmentBlueprint> {
        page(offset, limit)
        return tx.connection().query("SELECT * FROM assessment_blueprints ORDER BY id LIMIT ? OFFSET ?", limit, offset, map = ::read)
    }

    override fun insert(blueprint: AssessmentBlueprint) {
        check(
            tx.connection().write(
                """INSERT INTO assessment_blueprints(id,note_id,note_version_id,topic,aspects)
            VALUES (?,?,?,?,CAST(? AS jsonb))""",
                blueprint.id, blueprint.noteId, blueprint.noteVersionId, blueprint.topic,
                json.writeValueAsString(blueprint.aspects.map { StoredAspect.from(it) }),
            ) == 1,
        )
    }

    override fun deleteById(id: UUID) = tx.connection().write("DELETE FROM assessment_blueprints WHERE id = ?", id) == 1
    override fun deleteByNoteId(noteId: UUID) = tx.connection().write("DELETE FROM assessment_blueprints WHERE note_id = ?", noteId)
}
