package io.github.emiliyav.mindtrace.scheduling.domain.schedule

import java.time.LocalDate
import java.util.UUID

enum class RepetitionStatus { PLANNED, COMPLETED, CANCELLED }

data class Repetition(
    val id: UUID,
    val dueDate: LocalDate,
    val status: RepetitionStatus = RepetitionStatus.PLANNED,
    val completedOn: LocalDate? = null,
    val sessionId: UUID? = null,
    val score: Double? = null,
) {
    init {
        if (status == RepetitionStatus.COMPLETED) {
            require(completedOn != null && sessionId != null && score != null && score in 0.0..100.0)
        } else {
            require(completedOn == null && sessionId == null && score == null)
        }
    }
}
