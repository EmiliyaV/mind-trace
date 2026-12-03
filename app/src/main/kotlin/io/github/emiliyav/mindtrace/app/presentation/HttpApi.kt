package io.github.emiliyav.mindtrace.app.presentation

import io.github.emiliyav.mindtrace.app.AppComponents
import io.github.emiliyav.mindtrace.app.application.*
import io.github.emiliyav.mindtrace.app.application.assessment.StartReviewResult
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.configureJson
import io.ktor.http.*
import io.ktor.serialization.jackson.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.plugins.*
import io.ktor.server.plugins.calllogging.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

fun Application.api(c: AppComponents) {
    install(ContentNegotiation) { jackson { configureJson(this) } }
    install(CallLogging) {
        filter { call -> call.request.path() != "/health" }
        format { call -> "${call.request.httpMethod.value} ${call.request.path()} -> ${call.response.status()?.value ?: 0}" }
    }
    install(Authentication) {
        bearer("access-token") {
            realm = "mind-trace"
            authenticate { credential -> c.tokens.verify(credential.token)?.let { UserIdPrincipal(it.toString()) } }
        }
    }
    install(StatusPages) {
        exception<NotFound> { call, e -> call.fail(HttpStatusCode.NotFound, "NOT_FOUND", e.message ?: "Not found") }
        exception<Unauthorized> { call, _ -> call.fail(HttpStatusCode.Unauthorized, "UNAUTHORIZED", "Invalid credentials") }
        exception<Conflict> { call, e -> call.fail(HttpStatusCode.Conflict, "CONFLICT", e.message ?: "Conflict") }
        exception<DuplicateRecord> { call, _ -> call.fail(HttpStatusCode.Conflict, "DUPLICATE", "Record already exists") }
        exception<InvalidRequest> { call, e -> call.fail(HttpStatusCode.BadRequest, "INVALID_REQUEST", e.message ?: "Invalid input") }
        exception<BadRequestException> { call, _ -> call.fail(HttpStatusCode.BadRequest, "INVALID_BODY", "Invalid request body") }
        exception<io.ktor.server.plugins.ContentTransformationException> { call, _ -> call.fail(HttpStatusCode.BadRequest, "INVALID_JSON", "Invalid JSON") }
        exception<ExternalOperationFailed> { call, e ->
            call.application.log.warn("External operation failed: ${e.cause?.javaClass?.simpleName}")
            call.fail(HttpStatusCode.BadGateway, "EXTERNAL_FAILURE", e.message ?: "External operation failed")
        }
        exception<IllegalArgumentException> { call, _ -> call.fail(HttpStatusCode.BadRequest, "VALIDATION_FAILED", "Invalid input or domain value") }
        exception<java.sql.SQLException> { call, e ->
            call.application.log.error("Database error at ${call.request.path()}: SQLSTATE ${e.sqlState}")
            call.fail(HttpStatusCode.InternalServerError, "DATABASE_ERROR", "Database operation failed")
        }
        exception<Throwable> { call, e ->
            if (e is CancellationException) throw e
            call.application.log.error("Unhandled error at ${call.request.path()}: ${e.javaClass.simpleName}")
            call.fail(HttpStatusCode.InternalServerError, "INTERNAL_ERROR", "Internal server error")
        }
        status(HttpStatusCode.Unauthorized) { call, status -> call.fail(status, "UNAUTHORIZED", "Valid bearer token required") }
        status(HttpStatusCode.NotFound) { call, status -> call.fail(status, "NOT_FOUND", "Route not found") }
    }

    routing {
        get("/health") {
            val healthy = withContext(Dispatchers.IO) { runCatching { c.checkReadiness() }.isSuccess }
            if (healthy) {
                call.respond(mapOf("status" to "UP"))
            } else {
                call.fail(HttpStatusCode.ServiceUnavailable, "SERVICE_UNAVAILABLE", "Core service is not ready")
            }
        }
        route("/api/v1") {
            intercept(ApplicationCallPipeline.Plugins) {
                if (!c.isAccepting()) {
                    call.fail(HttpStatusCode.ServiceUnavailable, "SERVICE_UNAVAILABLE", "Core service is shutting down")
                    finish()
                }
            }
            route("/auth") {
                post("/register") {
                    val request = call.receive<RegisterRequest>()
                    validateEmail(request.email)
                    require(request.password.length in 12..256)
                    call.respond(HttpStatusCode.Created, c.users.register(request.email, request.password, zone(request.timeZone)).response())
                }
                post("/login") {
                    val request = call.receive<LoginRequest>()
                    validateEmail(request.email)
                    val login = c.users.login(request.email, request.password)
                    call.respond(LoginResponse(login.user.response(), login.token.value, login.token.expiresAt))
                }
            }
            authenticate("access-token") {
                get("/me") { call.respond(c.users.get(call.owner()).response()) }
                put("/me/time-zone") {
                    val request = call.receive<TimeZoneRequest>()
                    call.respond(c.users.changeTimeZone(call.owner(), zone(request.timeZone)).response())
                }
                route("/notes") {
                    get { call.respond(c.notes.list(call.owner()).map { it.response() }) }
                    post {
                        val request = call.receive<NoteRequest>().validated()
                        val note = c.notes.create(call.owner(), request.title, request.content)
                        call.response.headers.append(HttpHeaders.Location, "/api/v1/notes/${note.id}")
                        call.respond(HttpStatusCode.Created, note.response())
                    }
                    route("/{noteId}") {
                        get { call.respond(c.notes.get(call.owner(), call.id("noteId")).response()) }
                        put {
                            val request = call.receive<NoteRequest>().validated()
                            call.respond(c.notes.edit(call.owner(), call.id("noteId"), request.title, request.content).response())
                        }
                        delete {
                            c.notes.delete(call.owner(), call.id("noteId"))
                            call.respond(HttpStatusCode.NoContent)
                        }
                        post("/prepare") {
                            val note = c.notes.prepare(call.owner(), call.id("noteId"))
                            call.response.headers.append(HttpHeaders.Location, "/api/v1/notes/${note.id}")
                            call.respond(HttpStatusCode.Accepted, note.response())
                        }
                        get("/versions") { call.respond(c.notes.versions(call.owner(), call.id("noteId")).map { it.response() }) }
                        get("/versions/{versionId}") {
                            call.respond(c.notes.version(call.owner(), call.id("noteId"), call.id("versionId")).response())
                        }
                        get("/blueprint") {
                            val version = call.request.queryParameters["versionId"]?.let(::uuid)
                            call.respond(c.notes.blueprint(call.owner(), call.id("noteId"), version).response())
                        }
                        get("/schedule") { call.respond(c.schedules.get(call.owner(), call.id("noteId")).response()) }
                        get("/schedule/history") { call.respond(c.schedules.history(call.owner(), call.id("noteId")).map { it.response() }) }
                        route("/reviews") {
                            get { call.respond(c.reviews.history(call.owner(), call.id("noteId")).map { it.response() }) }
                            post {
                                val restart = call.request.queryParameters["restart"]?.let {
                                    it.toBooleanStrictOrNull() ?: throw InvalidRequest("restart must be true or false")
                                } ?: false
                                val start = c.reviews.start(call.owner(), call.id("noteId"), restart)
                                call.respond(if (start is StartReviewResult.Started) HttpStatusCode.Created else HttpStatusCode.OK, start.session.response())
                            }
                            route("/{sessionId}") {
                                get { call.respond(c.reviews.get(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                                post("/answers") {
                                    val request = call.receive<AnswerRequest>()
                                    if (request.text.isBlank() || request.text.length > 30_000) throw InvalidRequest("Answer must contain 1 to 30000 characters")
                                    call.respond(
                                        c.reviews.submitAnswer(
                                            call.owner(), call.id("noteId"), call.id("sessionId"),
                                            request.answerId, request.text, request.questionId,
                                        ).response(),
                                    )
                                }
                                post("/answers/audio") {
                                    val answerId = uuid(call.request.queryParameters["answerId"] ?: throw InvalidRequest("Missing answerId"))
                                    val questionId = call.request.queryParameters["questionId"]?.let(::uuid)
                                    val mediaType = call.request.contentType().toString()
                                    val bytes = call.receiveChannel().readRemaining(20L * 1024 * 1024 + 1).readByteArray()
                                    call.respond(
                                        c.reviews.submitAudio(
                                            call.owner(), call.id("noteId"), call.id("sessionId"), answerId, bytes, mediaType, questionId,
                                        ).response(),
                                    )
                                }
                                post("/resume") { call.respond(c.reviews.resume(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                                post("/advance") { call.respond(c.reviews.advance(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                                post("/interrupt") { call.respond(c.reviews.interrupt(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                                post("/stop") { call.respond(c.reviews.stop(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                                post("/preliminary") { call.respond(c.reviews.preliminaryFeedback(call.owner(), call.id("noteId"), call.id("sessionId")).response()) }
                            }
                        }
                    }
                }
                get("/schedules") { call.respond(c.schedules.list(call.owner()).map { it.response() }) }
                get("/schedules/due") { call.respond(c.schedules.due(call.owner()).map { it.response() }) }
                get("/schedules/planned") {
                    val from = date(call.request.queryParameters["from"])
                    val through = date(call.request.queryParameters["through"])
                    if (through.isBefore(from)) throw InvalidRequest("through must not be before from")
                    call.respond(c.schedules.planned(call.owner(), from, through).map { it.response() })
                }
            }
        }
    }
}

private suspend fun ApplicationCall.fail(status: HttpStatusCode, code: String, message: String) {
    respond(status, ApiError(code, message))
}

private fun ApplicationCall.owner(): UUID = uuid(principal<UserIdPrincipal>()?.name ?: throw Unauthorized("Missing principal"))
private fun ApplicationCall.id(name: String): UUID = uuid(parameters[name] ?: throw InvalidRequest("Missing $name"))
private fun uuid(value: String): UUID = try {
    UUID.fromString(value).also { require(it.toString().equals(value, ignoreCase = true)) }
} catch (_: IllegalArgumentException) {
    throw InvalidRequest("Invalid UUID")
}
private fun zone(value: String): ZoneId = try {
    ZoneId.of(value)
} catch (_: DateTimeException) {
    throw InvalidRequest("Invalid time zone")
}
private fun date(value: String?): LocalDate = try {
    LocalDate.parse(value ?: throw InvalidRequest("Date is required"))
} catch (_: DateTimeException) {
    throw InvalidRequest("Date must use YYYY-MM-DD")
}
private fun validateEmail(value: String) {
    val email = value.trim()
    if (email.length !in 3..254 || !Regex("^[^\\s@]+@[^\\s@]+$").matches(email)) throw InvalidRequest("Invalid email")
}
private fun NoteRequest.validated(): NoteRequest {
    if (title.isBlank() || title.length > 200) throw InvalidRequest("Title must contain 1 to 200 characters")
    if (content.isBlank() || content.length > 50_000) throw InvalidRequest("Content must contain 1 to 50000 characters")
    return this
}
