package io.github.emiliyav.mindtrace.assessment.domain.session

import java.util.UUID

class KnowledgeProgress(
    val knowledgeId: UUID,
    val masteryStatus: MasteryStatus = MasteryStatus.UNOBSERVED,
    val evidenceStatus: EvidenceStatus = EvidenceStatus.NOT_ASSESSED,
    evidence: List<Evidence> = emptyList(),
) {
    val evidence: List<Evidence> = java.util.List.copyOf(evidence)

    init {
        if (evidenceStatus == EvidenceStatus.NOT_ASSESSED) {
            require(this.evidence.isEmpty() && masteryStatus == MasteryStatus.UNOBSERVED)
        }
        if (evidenceStatus == EvidenceStatus.SUFFICIENT) {
            require(this.evidence.isNotEmpty() && masteryStatus != MasteryStatus.UNOBSERVED)
        }
        if (masteryStatus != MasteryStatus.UNOBSERVED) require(this.evidence.isNotEmpty())
    }

    fun withObservation(observation: KnowledgeObservation, answerId: UUID): KnowledgeProgress {
        require(observation.knowledgeId == knowledgeId)
        return KnowledgeProgress(
            knowledgeId,
            observation.masteryStatus,
            observation.evidenceStatus,
            (evidence + observation.excerpts.map { Evidence(answerId, it) }).distinct(),
        )
    }
}
