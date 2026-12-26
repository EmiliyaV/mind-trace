package io.github.emiliyav.mindtrace.notes.domain.blueprint

import java.util.UUID

data class KnowledgeItem(
    val id: UUID,
    val description: String,
    val criteria: List<String>,
    val expectedAnswer: String,
    val weight: Int,
    val required: Boolean,
    val sourceFragments: List<String>,
) {
    init {
        require(description.isNotBlank())
        require(criteria.isNotEmpty())
        require(criteria.all { it.isNotBlank() })
        require(expectedAnswer.isNotBlank())
        require(weight > 0) {
            "Weight must be positive"
        }
        require(sourceFragments.isNotEmpty())
        require(sourceFragments.all { it.isNotBlank() })
    }
}
