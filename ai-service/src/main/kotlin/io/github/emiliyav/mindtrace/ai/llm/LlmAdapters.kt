package io.github.emiliyav.mindtrace.ai.llm

import com.fasterxml.jackson.module.kotlin.readValue
import io.github.emiliyav.mindtrace.assessment.application.port.*
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.KnowledgeGrade
import io.github.emiliyav.mindtrace.assessment.domain.session.*
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintPreparer
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.github.emiliyav.mindtrace.notes.domain.blueprint.*
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import java.util.UUID

data class GeneratedKnowledge(
    val description: String,
    val criteria: List<String>,
    val expectedAnswer: String,
    val weight: Int,
    val required: Boolean,
    val sourceFragments: List<String>,
)

data class GeneratedAspect(val title: String, val knowledgeItems: List<GeneratedKnowledge>)
data class PreparationResponse(
    val sufficient: Boolean,
    val reason: String? = null,
    val topic: String? = null,
    val aspects: List<GeneratedAspect> = emptyList(),
)
data class ObservationResponse(
    val knowledgeId: UUID,
    val masteryStatus: MasteryStatus,
    val evidenceStatus: EvidenceStatus,
    val excerpts: List<String>,
)
data class AnalysisResponse(val observations: List<ObservationResponse>)
data class QuestionResponse(val goal: String, val text: String, val leading: Boolean)
data class GradeResponse(val grades: List<KnowledgeGrade>, val explanation: String)

class LlmBlueprintPreparer(private val llm: ChatCompletionsClient) : BlueprintPreparer {
    override suspend fun prepare(version: NoteVersion): PreparationOutcome {
        val reply = json.readValue<PreparationResponse>(
            llm.ask(
                "prepare",
                """Return {"sufficient":true,"topic":"...","aspects":[{"title":"...","knowledgeItems":[{"description":"...",
            "criteria":["..."],"expectedAnswer":"...","weight":1,"required":true,"sourceFragments":["verbatim text from the note"]}]}]}.
            If the note is too short or not meaningful return {"sufficient":false,"reason":"..."}.
            Each sourceFragment must be an exact substring of the original content. Use positive integer weights and no invented knowledge.
            Match the language of the note. Generate at most 12 aspects and 30 knowledge items.""",
                mapOf("title" to version.title, "content" to version.content),
            ).toString(),
        )
        if (!reply.sufficient) return PreparationOutcome.Insufficient(requireNotNull(reply.reason).also { require(it.isNotBlank()) })
        require(reply.aspects.size in 1..12 && reply.aspects.sumOf { it.knowledgeItems.size } <= 30)
        return PreparationOutcome.Ready(
            AssessmentBlueprint(
                UUID.randomUUID(), version.noteId, version.id,
                requireNotNull(reply.topic),
                reply.aspects.map { aspect ->
                    Aspect(
                        UUID.randomUUID(), aspect.title,
                        aspect.knowledgeItems.map { item ->
                            require(item.weight in 1..100)
                            KnowledgeItem(
                                UUID.randomUUID(), item.description, item.criteria, item.expectedAnswer, item.weight,
                                item.required, item.sourceFragments,
                            )
                        },
                    )
                },
            ),
        )
    }
}

class LlmAssessmentIntelligence(private val llm: ChatCompletionsClient) : AssessmentIntelligence {
    private fun context(blueprint: AssessmentBlueprint, progress: Map<UUID, KnowledgeProgress>) = mapOf(
        "topic" to blueprint.topic,
        "aspects" to blueprint.aspects,
        "progress" to progress.values.toList(),
    )

    override suspend fun analyze(context: AnalysisContext, answer: Answer): List<KnowledgeObservation> {
        val input = this.context(context.blueprint, context.progress) + mapOf(
            "relatedQuestion" to context.relatedQuestion, "answer" to answer,
        )
        val response = json.readValue<AnalysisResponse>(
            llm.ask(
                "analyze",
                """Analyze ONLY evidence in the current answer. Return {"observations":[{"knowledgeId":"existing UUID",
            "masteryStatus":"CORRECT|PARTIAL|INCORRECT|UNCERTAIN","evidenceStatus":"SUFFICIENT|INSUFFICIENT",
            "excerpts":["exact substring of answer.text"]}]}.
            Return an empty observations array if the answer contains no evidence. At most one observation per knowledgeId.
            Sufficient means enough evidence to assess this knowledge, not necessarily a correct answer.
            Respect existing progress; do not produce evidence for unmentioned facts.""",
                input,
            ).toString(),
        )
        return response.observations.map { KnowledgeObservation(it.knowledgeId, it.masteryStatus, it.evidenceStatus, it.excerpts) }
    }

    override suspend fun formulateQuestion(context: QuestionContext): Question {
        val response = json.readValue<QuestionResponse>(
            llm.ask(
                "question",
                """Return {"goal":"unique short assessment goal","text":"one concise question","leading":false}.
            Ask only about the given target. Do not repeat previous goals or reveal expected answers.
            Use the language of the material.""",
                mapOf(
                    "topic" to context.topic, "target" to context.target,
                    "progress" to context.progress, "previousQuestions" to context.previousQuestions,
                    "evidenceAnswers" to context.evidenceAnswers,
                ),
            ).toString(),
        )
        return Question(UUID.randomUUID(), context.target.id, response.goal, response.text, response.leading)
    }

    override suspend fun grade(context: GradingContext): GradingOutcome {
        val response = json.readValue<GradeResponse>(
            llm.ask(
                "grade",
                """Return {"grades":[{"knowledgeId":"existing UUID","quality":0,"evidenceAnswerId":"existing answer UUID",
            "explanation":"..."}],"explanation":"overall feedback"}.
            Give exactly one grade for each knowledge item with observed evidence, no grade for unobserved items.
            Choose an evidenceAnswerId actually linked to that item. Quality is integer 0..100, based on the source
            criteria, not independence; backend computes independence, coverage and final score. Match the user's language.""",
                this.context(context.blueprint, context.progress) + mapOf("evidenceAnswers" to context.evidenceAnswers),
            ).toString(),
        )
        return GradingOutcome(response.grades, response.explanation)
    }
}
