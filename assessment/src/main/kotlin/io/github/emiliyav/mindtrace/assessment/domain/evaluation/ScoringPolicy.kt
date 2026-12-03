package io.github.emiliyav.mindtrace.assessment.domain.evaluation

import io.github.emiliyav.mindtrace.assessment.domain.session.Answer
import io.github.emiliyav.mindtrace.assessment.domain.session.AnswerOrigin
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeProgress
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import java.util.UUID

data class ScoringPolicy(
    val neutralHigh: Double = 0.95,
    val neutralMedium: Double = 0.85,
    val neutralLow: Double = 0.70,
    val leading: Double = 0.50,
    val masteryThreshold: Int = 80,
) {
    init {
        require(listOf(neutralHigh, neutralMedium, neutralLow, leading).all { it in 0.0..1.0 })
        require(neutralHigh >= neutralMedium && neutralMedium >= neutralLow && neutralLow >= leading)
        require(masteryThreshold in 1..100)
    }

    fun evaluate(
        blueprint: AssessmentBlueprint,
        progress: Map<UUID, KnowledgeProgress>,
        answers: List<Answer>,
        grades: List<KnowledgeGrade>,
        kind: AssessmentKind,
        coverage: Double,
        explanation: String,
    ): AssessmentResult {
        val gradeById = grades.associateBy { it.knowledgeId }
        val answerById = answers.associateBy { it.id }
        val observedIds = progress.values.filter { it.evidence.isNotEmpty() }.map { it.knowledgeId }.toSet()
        require(gradeById.size == grades.size && gradeById.keys == observedIds)
        require(gradeById.keys.all { blueprint.findKnowledge(it) != null })
        val scores = blueprint.knowledgeItems.map { item ->
            val grade = gradeById[item.id]
            if (grade == null) {
                KnowledgeScore(item.id, 0, null, 0.0, "No assessable evidence")
            } else {
                require(progress.getValue(item.id).evidence.any { it.answerId == grade.evidenceAnswerId })
                val origin = requireNotNull(answerById[grade.evidenceAnswerId]).origin
                val factor = when (origin) {
                    AnswerOrigin.FREE_RECALL -> 1.0
                    AnswerOrigin.LEADING_QUESTION -> leading
                    AnswerOrigin.NEUTRAL_QUESTION -> when {
                        grade.quality >= 80 -> neutralHigh
                        grade.quality >= 50 -> neutralMedium
                        else -> neutralLow
                    }
                }
                KnowledgeScore(item.id, grade.quality, origin, factor, grade.explanation)
            }
        }
        val totalWeight = blueprint.knowledgeItems.sumOf { it.weight.toLong() }
        val weighted = scores.sumOf { it.score * requireNotNull(blueprint.findKnowledge(it.knowledgeId)).weight }
        return AssessmentResult(
            kind, weighted / totalWeight, coverage, explanation, scores,
            scores.filter { it.quality < masteryThreshold }.map { it.knowledgeId },
        )
    }
}
