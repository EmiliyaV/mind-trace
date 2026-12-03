package io.github.emiliyav.mindtrace.assessment.domain.session

import java.util.UUID

class KnowledgeObservation(
    val knowledgeId: UUID,
    val masteryStatus: MasteryStatus,
    val evidenceStatus: EvidenceStatus,
    excerpts: List<String>,
) {
    val excerpts: List<String> = java.util.List.copyOf(excerpts)

    init {
        require(evidenceStatus != EvidenceStatus.NOT_ASSESSED)
        require(this.excerpts.isNotEmpty() && this.excerpts.all { it.isNotBlank() })
        require(evidenceStatus != EvidenceStatus.SUFFICIENT || masteryStatus != MasteryStatus.UNOBSERVED)
    }
}
