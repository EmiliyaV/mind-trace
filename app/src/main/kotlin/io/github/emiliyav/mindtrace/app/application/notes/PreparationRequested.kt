package io.github.emiliyav.mindtrace.app.application.notes

import java.util.UUID

data class PreparationRequested(val attemptId: UUID, val noteId: UUID, val versionId: UUID)
