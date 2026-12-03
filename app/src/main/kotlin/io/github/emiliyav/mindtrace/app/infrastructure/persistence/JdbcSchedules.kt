package io.github.emiliyav.mindtrace.app.infrastructure.persistence

import com.fasterxml.jackson.module.kotlin.readValue
import io.github.emiliyav.mindtrace.scheduling.application.port.ScheduleRepository
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.Repetition
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionSchedule
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionStatus
import java.sql.ResultSet
import java.util.UUID

class JdbcScheduleRepository(private val tx: JdbcTransactionRunner) : ScheduleRepository {
    private fun readRepetition(row: ResultSet) = Repetition(
        row.uuid("id"), row.date("due_date"),
        RepetitionStatus.valueOf(row.getString("status")), row.dateOrNull("completed_on"), row.uuidOrNull("session_id"), row.doubleOrNull("score"),
    )

    private fun read(row: ResultSet): RepetitionSchedule {
        val id = row.uuid("id")
        val policy = json.readValue<StoredSchedulingPolicy>(row.getString("policy")).domain()
        val entries = tx.connection().query("SELECT * FROM repetitions WHERE schedule_id = ? ORDER BY position", id, map = ::readRepetition)
        return RepetitionSchedule.restore(id, row.uuid("note_id"), row.uuid("owner_id"), policy, entries)
    }

    override fun findById(id: UUID) = tx.connection().one("SELECT * FROM repetition_schedules WHERE id = ?", id, map = ::read)
    override fun findByNoteId(noteId: UUID) = tx.connection().one("SELECT * FROM repetition_schedules WHERE note_id = ?", noteId, map = ::read)
    override fun findByOwner(ownerId: UUID) = tx.connection().query(
        "SELECT * FROM repetition_schedules WHERE owner_id = ? ORDER BY id", ownerId, map = ::read,
    )

    override fun findAll(offset: Int, limit: Int): List<RepetitionSchedule> {
        page(offset, limit)
        return tx.connection().query("SELECT * FROM repetition_schedules ORDER BY id LIMIT ? OFFSET ?", limit, offset, map = ::read)
    }

    override fun insert(schedule: RepetitionSchedule) {
        check(
            tx.connection().write(
                """INSERT INTO repetition_schedules(id,note_id,owner_id,policy)
            VALUES (?,?,?,CAST(? AS jsonb))""",
                schedule.id, schedule.noteId, schedule.ownerId,
                json.writeValueAsString(StoredSchedulingPolicy.from(schedule.policy)),
            ) == 1,
        )
        storeEntries(schedule)
    }

    override fun save(schedule: RepetitionSchedule) {
        check(
            tx.connection().write(
                "UPDATE repetition_schedules SET policy=CAST(? AS jsonb) WHERE id=? AND note_id=? AND owner_id=?",
                json.writeValueAsString(StoredSchedulingPolicy.from(schedule.policy)), schedule.id, schedule.noteId, schedule.ownerId,
            ) == 1,
        )
        storeEntries(schedule)
    }

    private fun storeEntries(schedule: RepetitionSchedule) {
        schedule.repetitions.forEachIndexed { index, r ->
            val updated = tx.connection().write(
                """UPDATE repetitions SET position=?,due_date=?,status=?,completed_on=?,session_id=?,score=?
                WHERE id=? AND schedule_id=? AND note_id=?""",
                index, r.dueDate, r.status, r.completedOn, r.sessionId, r.score,
                r.id, schedule.id, schedule.noteId,
            )
            if (updated == 0) {
                check(
                    tx.connection().write(
                        """INSERT INTO repetitions(id,schedule_id,note_id,position,due_date,status,completed_on,session_id,score)
                    VALUES (?,?,?,?,?,?,?,?,?)""",
                        r.id, schedule.id, schedule.noteId, index, r.dueDate, r.status, r.completedOn,
                        r.sessionId, r.score,
                    ) == 1,
                )
            }
        }
    }

    override fun deleteById(id: UUID) = tx.connection().write("DELETE FROM repetition_schedules WHERE id = ?", id) == 1
    override fun deleteByNoteId(noteId: UUID) = tx.connection().write("DELETE FROM repetition_schedules WHERE note_id = ?", noteId) == 1
}
