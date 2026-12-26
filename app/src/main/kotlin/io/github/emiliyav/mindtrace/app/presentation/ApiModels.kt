package io.github.emiliyav.mindtrace.app.presentation

import io.github.emiliyav.mindtrace.app.application.scheduling.DueReview
import io.github.emiliyav.mindtrace.assessment.domain.evaluation.AssessmentResult
import io.github.emiliyav.mindtrace.assessment.domain.session.ReviewSession
import io.github.emiliyav.mindtrace.notes.domain.blueprint.AssessmentBlueprint
import io.github.emiliyav.mindtrace.notes.domain.note.Note
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.Repetition
import io.github.emiliyav.mindtrace.scheduling.domain.schedule.RepetitionSchedule
import io.github.emiliyav.mindtrace.users.domain.user.User
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class RegisterRequest(val email: String, val password: String, val timeZone: String = "UTC")
data class LoginRequest(val email: String, val password: String)
data class TimeZoneRequest(val timeZone: String)
data class NoteRequest(val title: String, val content: String)
data class AnswerRequest(val answerId: UUID, val text: String, val questionId: UUID? = null)
data class ApiError(val code: String, val message: String)
data class UserResponse(val id: UUID, val email: String, val createdAt: Instant, val timeZone: String)
data class LoginResponse(val user: UserResponse, val accessToken: String, val expiresAt: Instant, val tokenType: String = "Bearer")
data class NoteResponse(
    val id: UUID,
    val ownerId: UUID,
    val currentVersion: VersionResponse,
    val preparationStatus: String,
    val blueprintId: UUID?,
    val preparationMessage: String?,
)
data class VersionResponse(val id: UUID, val noteId: UUID, val number: Int, val title: String, val content: String, val createdAt: Instant)
data class BlueprintResponse(val id: UUID, val noteId: UUID, val noteVersionId: UUID, val topic: String, val aspects: List<AspectResponse>)
data class AspectResponse(val id: UUID, val title: String, val knowledgeItems: List<KnowledgeResponse>)
data class KnowledgeResponse(
    val id: UUID,
    val description: String,
    val criteria: List<String>,
    val expectedAnswer: String,
    val weight: Int,
    val required: Boolean,
    val sourceFragments: List<String>,
)
data class AnswerResponse(val id: UUID, val questionId: UUID?, val text: String, val origin: String, val submittedAt: Instant)
data class QuestionResponse(val id: UUID, val knowledgeId: UUID, val text: String)
data class EvidenceResponse(val answerId: UUID, val excerpt: String)
data class ProgressResponse(val knowledgeId: UUID, val masteryStatus: String, val evidenceStatus: String, val evidence: List<EvidenceResponse>)
data class ScoreResponse(val knowledgeId: UUID, val quality: Int, val origin: String?, val independence: Double, val score: Double, val explanation: String)
data class ResultResponse(
    val kind: String,
    val score: Double,
    val coverage: Double,
    val explanation: String,
    val knowledgeScores: List<ScoreResponse>,
    val insufficientlyMasteredIds: List<UUID>,
)
data class SessionResponse(
    val id: UUID,
    val noteId: UUID,
    val noteVersionId: UUID,
    val blueprintId: UUID,
    val repetitionId: UUID?,
    val status: String,
    val createdAt: Instant,
    val startedAt: Instant?,
    val expiresAt: Instant?,
    val closedAt: Instant?,
    val closureReason: String?,
    val coverage: Double,
    val canContinueIncomplete: Boolean,
    val answers: List<AnswerResponse>,
    val questions: List<QuestionResponse>,
    val pendingQuestion: QuestionResponse?,
    val progress: List<ProgressResponse>,
    val result: ResultResponse?,
)
data class RepetitionResponse(
    val id: UUID,
    val dueDate: LocalDate,
    val status: String,
    val completedOn: LocalDate?,
    val sessionId: UUID?,
    val score: Double?,
)
data class ScheduleResponse(val id: UUID, val noteId: UUID, val repetitions: List<RepetitionResponse>)
data class DueResponse(
    val noteId: UUID,
    val repetition: RepetitionResponse,
    val continuableSessionId: UUID?,
    val overdueDays: Long,
    val readyForReview: Boolean,
)

fun User.response() = UserResponse(id, email, createdAt, timeZone.id)
fun NoteVersion.response() = VersionResponse(id, noteId, number, title, content, createdAt)
fun Note.response() = NoteResponse(id, ownerId, currentVersion.response(), preparationStatus.name, blueprintId, preparationMessage)
fun AssessmentBlueprint.response() = BlueprintResponse(
    id, noteId, noteVersionId, topic,
    aspects.map { aspect ->
        AspectResponse(
            aspect.id, aspect.title,
            aspect.knowledgeItems.map {
                KnowledgeResponse(it.id, it.description, it.criteria, it.expectedAnswer, it.weight, it.required, it.sourceFragments)
            },
        )
    },
)
fun AssessmentResult.response() = ResultResponse(
    kind.name, score, coverage, explanation,
    knowledgeScores.map { ScoreResponse(it.knowledgeId, it.quality, it.origin?.name, it.independence, it.score, it.explanation) },
    insufficientlyMasteredIds,
)
fun ReviewSession.response(): SessionResponse {
    val questionDtos = questions.map { QuestionResponse(it.id, it.knowledgeId, it.text) }
    val pending = questionDtos.lastOrNull()?.takeIf { question -> answers.none { it.questionId == question.id } }
    return SessionResponse(
        id, noteId, noteVersionId, blueprint.id, repetitionId, status.name, createdAt, startedAt, expiresAt,
        closedAt, closureReason?.name, coverage, canContinueIncomplete,
        answers.map { AnswerResponse(it.id, it.questionId, it.text, it.origin.name, it.submittedAt) }, questionDtos,
        pending?.takeIf { status.name == "QUESTIONING" },
        knowledgeProgress.values.sortedBy { it.knowledgeId }.map { p ->
            ProgressResponse(
                p.knowledgeId, p.masteryStatus.name,
                p.evidenceStatus.name, p.evidence.map { EvidenceResponse(it.answerId, it.excerpt) },
            )
        },
        result?.response(),
    )
}
fun Repetition.response() = RepetitionResponse(id, dueDate, status.name, completedOn, sessionId, score)
fun RepetitionSchedule.response() = ScheduleResponse(id, noteId, repetitions.map { it.response() })
fun DueReview.response() = DueResponse(noteId, repetition.response(), continuableSessionId, overdueDays, readyForReview)
