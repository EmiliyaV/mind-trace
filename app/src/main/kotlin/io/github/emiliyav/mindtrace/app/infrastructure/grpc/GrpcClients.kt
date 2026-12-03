package io.github.emiliyav.mindtrace.app.infrastructure.grpc

import com.google.protobuf.ByteString
import io.github.emiliyav.mindtrace.assessment.application.port.*
import io.github.emiliyav.mindtrace.assessment.domain.session.Answer
import io.github.emiliyav.mindtrace.contracts.*
import io.github.emiliyav.mindtrace.notes.application.port.BlueprintPreparer
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.github.emiliyav.mindtrace.notes.domain.note.NoteVersion
import io.grpc.Channel
import io.grpc.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

class AiClient(channel: Channel, private val timeoutSeconds: Long) :
    BlueprintPreparer,
    AssessmentIntelligence {
    private val stub = AssessmentAiGrpcKt.AssessmentAiCoroutineStub(channel)
    private fun call() = stub.withDeadlineAfter(timeoutSeconds, TimeUnit.SECONDS)

    override suspend fun prepare(version: NoteVersion): PreparationOutcome {
        val request = version.wire()
        val reply = retryPreparation { call().withWaitForReady().prepare(request) }
        return when (reply.outcomeCase) {
            PrepareReply.OutcomeCase.BLUEPRINT -> PreparationOutcome.Ready(reply.blueprint.domain())
            PrepareReply.OutcomeCase.INSUFFICIENT_REASON -> PreparationOutcome.Insufficient(reply.insufficientReason)
            else -> error("AI did not return a preparation result")
        }
    }

    override suspend fun analyze(context: AnalysisContext, answer: Answer) = call().analyze(
        AnalyzeRequest.newBuilder()
            .setBlueprint(context.blueprint.wire())
            .addAllProgress(context.progress.values.map { it.wire() })
            .apply { context.relatedQuestion?.let { setRelatedQuestion(it.wire()) } }
            .setAnswer(answer.wire())
            .build(),
    ).observationsList.map { it.domain() }

    override suspend fun formulateQuestion(context: QuestionContext) = call().formulateQuestion(
        QuestionRequest.newBuilder()
            .setTopic(context.topic)
            .setTarget(context.target.wire())
            .setProgress(context.progress.wire())
            .addAllPreviousQuestions(context.previousQuestions.map { it.wire() })
            .addAllEvidenceAnswers(context.evidenceAnswers.map { it.wire() })
            .build(),
    ).domain()

    override suspend fun grade(context: GradingContext): GradingOutcome {
        val reply = call().grade(
            GradeRequest.newBuilder()
                .setBlueprint(context.blueprint.wire())
                .addAllProgress(context.progress.values.map { it.wire() })
                .addAllEvidenceAnswers(context.evidenceAnswers.map { it.wire() })
                .build(),
        )
        return GradingOutcome(reply.gradesList.map { it.domain() }, reply.explanation)
    }

    private suspend fun retryPreparation(call: suspend () -> PrepareReply): PrepareReply {
        for (attempt in 1..2) {
            try {
                return call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (Status.fromThrowable(e).code !in retryable) throw e
                delay(500L * attempt)
            }
        }
        return call()
    }

    private companion object {
        val retryable = setOf(Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED, Status.Code.RESOURCE_EXHAUSTED)
    }
}

class SpeechClient(channel: Channel, private val timeoutSeconds: Long) : AudioTranscriber {
    private val stub = SpeechGrpcKt.SpeechCoroutineStub(channel)

    override suspend fun transcribe(audio: ByteArray, contentType: String): String =
        stub.withDeadlineAfter(timeoutSeconds, TimeUnit.SECONDS).transcribe(
            TranscribeRequest.newBuilder().setAudio(ByteString.copyFrom(audio)).setContentType(contentType).build(),
        ).text
}
