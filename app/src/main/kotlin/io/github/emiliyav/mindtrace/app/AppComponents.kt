package io.github.emiliyav.mindtrace.app

import com.zaxxer.hikari.HikariDataSource
import io.github.emiliyav.mindtrace.app.application.assessment.ReviewUseCases
import io.github.emiliyav.mindtrace.app.application.notes.NoteUseCases
import io.github.emiliyav.mindtrace.app.application.scheduling.ScheduleUseCases
import io.github.emiliyav.mindtrace.app.application.users.UserUseCases
import io.github.emiliyav.mindtrace.app.infrastructure.grpc.AiClient
import io.github.emiliyav.mindtrace.app.infrastructure.grpc.SpeechClient
import io.github.emiliyav.mindtrace.app.infrastructure.kafka.PreparationWorker
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.*
import io.github.emiliyav.mindtrace.app.infrastructure.security.JwtTokens
import io.github.emiliyav.mindtrace.app.infrastructure.security.Pbkdf2PasswordHasher
import io.grpc.ManagedChannel
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AppComponents(
    val users: UserUseCases,
    val notes: NoteUseCases,
    val reviews: ReviewUseCases,
    val schedules: ScheduleUseCases,
    val tokens: JwtTokens,
    private val source: HikariDataSource,
    private val worker: PreparationWorker,
    private val channels: List<ManagedChannel>,
) : AutoCloseable {
    private val accepting = AtomicBoolean(true)
    fun isAccepting() = accepting.get()

    fun checkReadiness() {
        source.connection.use { connection -> check(connection.isValid(2)) }
        check(worker.isReady())
    }

    fun stopAccepting() {
        accepting.set(false)
        worker.stopAccepting()
    }

    override fun close() {
        stopAccepting()
        try {
            worker.close()
        } finally {
            channels.forEach { it.shutdown() }
            channels.forEach { if (!it.awaitTermination(2, TimeUnit.SECONDS)) it.shutdownNow() }
        }
    }
}

fun components(config: AppConfig, source: HikariDataSource): AppComponents {
    val tx = JdbcTransactionRunner(source)
    val users = JdbcUserRepository(tx)
    val credentials = JdbcCredentialRepository(tx)
    val notes = JdbcNoteRepository(tx)
    val blueprints = JdbcBlueprintRepository(tx)
    val reviews = JdbcReviewRepository(tx, blueprints)
    val schedules = JdbcScheduleRepository(tx)
    val aiChannel = channel(config.aiTarget)
    val speechChannel = channel(config.speechTarget)
    val ai = AiClient(aiChannel, config.aiTimeoutSeconds)
    val outbox = PreparationOutbox(tx)
    val noteUseCases = NoteUseCases(notes, blueprints, reviews, schedules, users, tx, ai, outbox::enqueue)
    val tokens = JwtTokens(config.jwtSecret)
    return AppComponents(
        UserUseCases(users, credentials, tx, Pbkdf2PasswordHasher(), tokens),
        noteUseCases,
        ReviewUseCases(notes, blueprints, reviews, schedules, users, tx, ai, SpeechClient(speechChannel, config.speechTimeoutSeconds)),
        ScheduleUseCases(notes, schedules, reviews, users, tx),
        tokens, source, PreparationWorker(config.kafkaBrokers, outbox, noteUseCases), listOf(aiChannel, speechChannel),
    )
}

private fun channel(target: String) = NettyChannelBuilder.forTarget(target).usePlaintext()
    .disableRetry().maxInboundMessageSize(16 * 1024 * 1024).build()
