package io.github.emiliyav.mindtrace.notes.domain.blueprint

import java.util.UUID

class Aspect(
    val id: UUID,
    val title: String,
    knowledgeItems: List<KnowledgeItem>,
) {
    val knowledgeItems: List<KnowledgeItem> = java.util.List.copyOf(knowledgeItems)

    init {
        require(title.isNotBlank())
        require(this.knowledgeItems.isNotEmpty())
        require(this.knowledgeItems.distinctBy { it.id }.size == this.knowledgeItems.size)
    }
}
