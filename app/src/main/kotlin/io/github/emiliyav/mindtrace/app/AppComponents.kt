package io.github.emiliyav.mindtrace.app

import io.github.emiliyav.mindtrace.app.application.assessment.ReviewUseCases
import io.github.emiliyav.mindtrace.app.application.notes.NoteUseCases
import io.github.emiliyav.mindtrace.app.application.scheduling.ScheduleUseCases
import io.github.emiliyav.mindtrace.app.application.users.UserUseCases
import io.github.emiliyav.mindtrace.app.infrastructure.llm.ChatCompletionsClient
import io.github.emiliyav.mindtrace.app.infrastructure.llm.LlmAssessmentIntelligence
import io.github.emiliyav.mindtrace.app.infrastructure.llm.LlmBlueprintPreparer
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.*
import io.github.emiliyav.mindtrace.app.infrastructure.security.JwtTokens
import io.github.emiliyav.mindtrace.app.infrastructure.security.Pbkdf2PasswordHasher
import io.github.emiliyav.mindtrace.assessment.application.port.AudioTranscriber
import com.zaxxer.hikari.HikariDataSource
import java.time.Duration

class AppComponents(
    val users: UserUseCases,
    val notes: NoteUseCases,
    val reviews: ReviewUseCases,
    val schedules: ScheduleUseCases,
    val tokens: JwtTokens,
    private val source: HikariDataSource
) {
    fun checkDatabase() { source.connection.use { connection -> check(connection.isValid(2)) } }
}

fun components(config: AppConfig, source: HikariDataSource): AppComponents {
    val tx = JdbcTransactionRunner(source)
    val users = JdbcUserRepository(tx)
    val credentials = JdbcCredentialRepository(tx)
    val notes = JdbcNoteRepository(tx)
    val blueprints = JdbcBlueprintRepository(tx)
    val reviews = JdbcReviewRepository(tx, blueprints)
    val schedules = JdbcScheduleRepository(tx)
    val llm = ChatCompletionsClient(config.llmEndpoint, config.llmKey, config.llmModel,
        Duration.ofSeconds(config.llmTimeoutSeconds))
    val tokens = JwtTokens(config.jwtSecret)
    return AppComponents(
        UserUseCases(users, credentials, tx, Pbkdf2PasswordHasher(), tokens),
        NoteUseCases(notes, blueprints, reviews, schedules, users, tx, LlmBlueprintPreparer(llm)),
        ReviewUseCases(notes, blueprints, reviews, schedules, users, tx, LlmAssessmentIntelligence(llm),
            AudioTranscriber { _, _ -> error("Audio transcription is not enabled in Lab 1") }),
        ScheduleUseCases(notes, schedules, reviews, users, tx),
        tokens, source
    )
}
