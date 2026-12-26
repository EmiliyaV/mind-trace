package io.github.emiliyav.mindtrace.assessment.domain.session

import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.blueprint.KnowledgeItem
import java.time.Duration
import java.util.UUID

data class ReviewPolicy(
    val minimumCoverage: Double = 85.0,
    val maxQuestionsPerKnowledge: Int = 2,
    val maxQuestions: Int = 10,
    val maxDuration: Duration = Duration.ofHours(48),
    val maxContinuationRounds: Int = 2,
) {
    init {
        require(minimumCoverage > 0.0 && minimumCoverage <= 100.0)
        require(maxQuestionsPerKnowledge > 0 && maxQuestions > 0)
        require(!maxDuration.isZero && !maxDuration.isNegative)
        require(maxContinuationRounds >= 0)
    }

    fun coverage(blueprint: AssessmentBlueprint, progress: Map<UUID, KnowledgeProgress>): Double {
        val total = blueprint.knowledgeItems.sumOf { it.weight.toLong() }
        val covered = blueprint.knowledgeItems.filter { progress[it.id]?.evidenceStatus == EvidenceStatus.SUFFICIENT }
            .sumOf { it.weight.toLong() }
        return 100.0 * covered / total
    }

    fun isSufficient(blueprint: AssessmentBlueprint, progress: Map<UUID, KnowledgeProgress>): Boolean =
        blueprint.knowledgeItems.filter { it.required }.all { progress[it.id]?.evidenceStatus == EvidenceStatus.SUFFICIENT } &&
            coverage(blueprint, progress) >= minimumCoverage

    fun nextTarget(blueprint: AssessmentBlueprint, progress: Map<UUID, KnowledgeProgress>, questions: List<Question>): KnowledgeItem? {
        if (questions.size >= maxQuestions || isSufficient(blueprint, progress)) return null
        val counts = questions.groupingBy { it.knowledgeId }.eachCount()
        return blueprint.knowledgeItems.asSequence()
            .filter { progress[it.id]?.evidenceStatus != EvidenceStatus.SUFFICIENT }
            .filter { (counts[it.id] ?: 0) < maxQuestionsPerKnowledge }
            .sortedWith(compareByDescending<KnowledgeItem> { it.required }.thenByDescending { it.weight }.thenBy { it.id })
            .firstOrNull()
    }
}
