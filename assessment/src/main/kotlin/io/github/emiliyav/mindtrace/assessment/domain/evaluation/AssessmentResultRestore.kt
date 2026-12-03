package io.github.emiliyav.mindtrace.assessment.domain.evaluation

import java.util.UUID

fun restoreAssessmentResult(
    kind: AssessmentKind,
    score: Double,
    coverage: Double,
    explanation: String,
    knowledgeScores: List<KnowledgeScore>,
    insufficientlyMasteredIds: List<UUID>,
): AssessmentResult = AssessmentResult(kind, score, coverage, explanation, knowledgeScores, insufficientlyMasteredIds)
