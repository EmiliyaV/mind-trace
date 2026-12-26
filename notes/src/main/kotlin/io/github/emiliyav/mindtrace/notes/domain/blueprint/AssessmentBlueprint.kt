package io.github.emiliyav.mindtrace.notes.domain.blueprint

import java.util.UUID

class AssessmentBlueprint(
    val id: UUID,
    val noteId: UUID,
    val noteVersionId: UUID,
    val topic: String,
    aspects: List<Aspect>,
) {
    val aspects: List<Aspect> = java.util.List.copyOf(aspects)
    val knowledgeItems: List<KnowledgeItem> = java.util.List.copyOf(this.aspects.flatMap { it.knowledgeItems })
    private val byId = knowledgeItems.associateBy { it.id }

    init {
        require(topic.isNotBlank())
        require(this.aspects.isNotEmpty())
        require(this.aspects.distinctBy { it.id }.size == this.aspects.size)
        require(byId.size == knowledgeItems.size)
    }

    fun findKnowledge(id: UUID): KnowledgeItem? = byId[id]
}
