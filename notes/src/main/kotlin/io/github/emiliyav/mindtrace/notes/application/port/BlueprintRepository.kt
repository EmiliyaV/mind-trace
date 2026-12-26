package io.github.emiliyav.mindtrace.notes.application.port

import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import java.util.UUID

interface BlueprintRepository {
    fun findById(id: UUID): AssessmentBlueprint?
    fun findByVersionId(versionId: UUID): AssessmentBlueprint?
    fun findByNoteId(noteId: UUID): List<AssessmentBlueprint>
    fun findAll(offset: Int, limit: Int): List<AssessmentBlueprint>
    fun existsById(id: UUID): Boolean = findById(id) != null
    fun insert(blueprint: AssessmentBlueprint)
    fun deleteById(id: UUID): Boolean
    fun deleteByNoteId(noteId: UUID): Int
}
