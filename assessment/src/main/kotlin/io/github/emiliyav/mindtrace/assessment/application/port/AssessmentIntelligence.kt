package io.github.emiliyav.mindtrace.assessment.application.port

import io.github.emiliyav.mindtrace.assessment.domain.evaluation.KnowledgeGrade
import io.github.emiliyav.mindtrace.assessment.domain.session.Answer
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeObservation
import io.github.emiliyav.mindtrace.assessment.domain.session.KnowledgeProgress
import io.github.emiliyav.mindtrace.assessment.domain.session.Question
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.blueprint.KnowledgeItem
import java.util.UUID

data class AnalysisContext(
    val blueprint: AssessmentBlueprint,
    val progress: Map<UUID, KnowledgeProgress>,
    val relatedQuestion: Question?,
)

data class QuestionContext(
    val topic: String,
    val target: KnowledgeItem,
    val progress: KnowledgeProgress,
    val previousQuestions: List<Question>,
    val evidenceAnswers: List<Answer>,
)

data class GradingContext(
    val blueprint: AssessmentBlueprint,
    val progress: Map<UUID, KnowledgeProgress>,
    val evidenceAnswers: List<Answer>,
)

data class GradingOutcome(val grades: List<KnowledgeGrade>, val explanation: String)

interface AssessmentIntelligence {
    suspend fun analyze(context: AnalysisContext, answer: Answer): List<KnowledgeObservation>
    suspend fun formulateQuestion(context: QuestionContext): Question
    suspend fun grade(context: GradingContext): GradingOutcome
}
