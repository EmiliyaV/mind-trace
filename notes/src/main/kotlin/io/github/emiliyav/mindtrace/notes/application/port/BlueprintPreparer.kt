package io.github.emiliyav.mindtrace.notes.application.port

import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion

sealed interface PreparationOutcome {
    data class Ready(val blueprint: AssessmentBlueprint) : PreparationOutcome
    data class Insufficient(val reason: String) : PreparationOutcome
}

fun interface BlueprintPreparer {
    suspend fun prepare(version: NoteVersion): PreparationOutcome
}
