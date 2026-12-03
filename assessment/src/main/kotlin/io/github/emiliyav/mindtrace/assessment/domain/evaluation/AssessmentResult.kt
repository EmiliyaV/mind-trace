package io.github.emiliyav.mindtrace.assessment.domain.evaluation

import io.github.emiliyav.mindtrace.assessment.domain.session.AnswerOrigin
import java.util.UUID

enum class AssessmentKind { FINAL, PRELIMINARY }

data class KnowledgeGrade(
    val knowledgeId: UUID,
    val quality: Int,
    val evidenceAnswerId: UUID,
    val explanation: String,
) {
    init {
        require(quality in 0..100)
        require(explanation.isNotBlank())
    }
}

data class KnowledgeScore(
    val knowledgeId: UUID,
    val quality: Int,
    val origin: AnswerOrigin?,
    val independence: Double,
    val explanation: String,
) {
    val score: Double get() = quality * independence

    init {
        require(quality in 0..100)
        require(independence in 0.0..1.0)
        require(origin != null || quality == 0)
        require(explanation.isNotBlank())
    }
}

class AssessmentResult internal constructor(
    val kind: AssessmentKind,
    val score: Double,
    val coverage: Double,
    val explanation: String,
    knowledgeScores: List<KnowledgeScore>,
    insufficientlyMasteredIds: List<UUID>,
) {
    val knowledgeScores: List<KnowledgeScore> = java.util.List.copyOf(knowledgeScores)
    val insufficientlyMasteredIds: List<UUID> = java.util.List.copyOf(insufficientlyMasteredIds)

    init {
        require(score in 0.0..100.0 && coverage in 0.0..100.0)
        require(explanation.isNotBlank())
    }
}
