package io.github.emiliyav.mindtrace.assessment.domain.session

import java.util.UUID

data class Question(
    val id: UUID,
    val knowledgeId: UUID,
    val goal: String,
    val text: String,
    val leading: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && text.isNotBlank())
    }
}
