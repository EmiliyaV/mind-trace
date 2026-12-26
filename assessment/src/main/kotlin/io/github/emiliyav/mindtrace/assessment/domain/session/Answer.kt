package io.github.emiliyav.mindtrace.assessment.domain.session

import java.time.Instant
import java.util.UUID

data class Answer(
    val id: UUID,
    val text: String,
    val questionId: UUID?,
    val origin: AnswerOrigin,
    val submittedAt: Instant,
) {
    init {
        require(text.isNotBlank())
        require((questionId == null) == (origin == AnswerOrigin.FREE_RECALL))
    }
}
