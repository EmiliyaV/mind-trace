package io.github.emiliyav.mindtrace.ai

import io.github.emiliyav.mindtrace.ai.llm.ChatCompletionsClient
import io.github.emiliyav.mindtrace.ai.llm.LlmAssessmentIntelligence
import io.github.emiliyav.mindtrace.ai.llm.LlmBlueprintPreparer
import io.github.emiliyav.mindtrace.ai.llm.TemporaryLlmFailure
import io.github.emiliyav.mindtrace.assessment.application.port.AnalysisContext
import io.github.emiliyav.mindtrace.assessment.application.port.GradingContext
import io.github.emiliyav.mindtrace.assessment.application.port.QuestionContext
import io.github.emiliyav.mindtrace.contracts.*
import io.github.emiliyav.mindtrace.notes.application.port.PreparationOutcome
import io.grpc.BindableService
import io.grpc.Status
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import io.grpc.protobuf.services.HealthStatusManager
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.util.concurrent.TimeUnit

fun assessmentAi(client: ChatCompletionsClient): BindableService = AssessmentAiService(client)

private class AssessmentAiService(client: ChatCompletionsClient) : AssessmentAiGrpcKt.AssessmentAiCoroutineImplBase() {
    private val preparer = LlmBlueprintPreparer(client)
    private val intelligence = LlmAssessmentIntelligence(client)

    override suspend fun prepare(request: PrepareRequest): PrepareReply {
        val version = request.domain()
        return llmResult {
            val reply = PrepareReply.newBuilder()
            when (val outcome = preparer.prepare(version)) {
                is PreparationOutcome.Ready -> reply.setBlueprint(outcome.blueprint.wire())
                is PreparationOutcome.Insufficient -> reply.setInsufficientReason(outcome.reason)
            }.build()
        }
    }

    override suspend fun analyze(request: AnalyzeRequest): AnalyzeReply {
        val context = AnalysisContext(
            request.blueprint.domain(),
            request.progressList.map { it.domain() }.associateBy { it.knowledgeId },
            if (request.hasRelatedQuestion()) request.relatedQuestion.domain() else null,
        )
        val answer = request.answer.domain()
        return llmResult {
            AnalyzeReply.newBuilder().addAllObservations(intelligence.analyze(context, answer).map { it.wire() }).build()
        }
    }

    override suspend fun formulateQuestion(request: QuestionRequest): Question {
        val context = QuestionContext(
            request.topic, request.target.domain(), request.progress.domain(),
            request.previousQuestionsList.map { it.domain() }, request.evidenceAnswersList.map { it.domain() },
        )
        return llmResult { intelligence.formulateQuestion(context).wire() }
    }

    override suspend fun grade(request: GradeRequest): GradeReply {
        val context = GradingContext(
            request.blueprint.domain(), request.progressList.map { it.domain() }.associateBy { it.knowledgeId },
            request.evidenceAnswersList.map { it.domain() },
        )
        return llmResult {
            val result = intelligence.grade(context)
            GradeReply.newBuilder().addAllGrades(result.grades.map { it.wire() }).setExplanation(result.explanation).build()
        }
    }

    private suspend fun <T> llmResult(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: TemporaryLlmFailure) {
        throw Status.UNAVAILABLE.withDescription("Temporary LLM failure").asException()
    } catch (_: Exception) {
        throw Status.FAILED_PRECONDITION.withDescription("LLM request or result is invalid").asException()
    }
}

fun main(args: Array<String>) {
    if (args.singleOrNull() == "healthcheck") {
        val channel = io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder.forAddress("127.0.0.1", aiPort()).usePlaintext().build()
        try {
            val reply = io.grpc.health.v1.HealthGrpc.newBlockingStub(channel).withDeadlineAfter(2, TimeUnit.SECONDS)
                .check(io.grpc.health.v1.HealthCheckRequest.getDefaultInstance())
            check(reply.status == io.grpc.health.v1.HealthCheckResponse.ServingStatus.SERVING)
        } finally {
            channel.shutdownNow()
        }
        return
    }

    val env = System.getenv()
    val timeout = (env["LLM_TIMEOUT_SECONDS"]?.toLongOrNull() ?: 60).also { require(it in 1..240) }
    ChatCompletionsClient(
        env["LLM_ENDPOINT"], env["LLM_API_KEY"], env["LLM_MODEL"], Duration.ofSeconds(timeout),
    ).use { client ->
        val health = HealthStatusManager()
        val server = NettyServerBuilder.forPort(aiPort())
            .maxInboundMessageSize(16 * 1024 * 1024)
            .addService(assessmentAi(client))
            .addService(health.healthService)
            .build()
            .start()
        val stopped = java.util.concurrent.CountDownLatch(1)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                try {
                    health.enterTerminalState()
                    if (!server.shutdown().awaitTermination(18, TimeUnit.SECONDS)) {
                        server.shutdownNow().awaitTermination(2, TimeUnit.SECONDS)
                    }
                    client.close()
                } finally {
                    stopped.countDown()
                }
            },
        )
        stopped.await()
    }
}

private fun aiPort() = System.getenv("AI_PORT")?.toInt() ?: 9090
