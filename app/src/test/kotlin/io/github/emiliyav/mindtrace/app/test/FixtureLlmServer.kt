package io.github.emiliyav.mindtrace.app.test

import com.fasterxml.jackson.databind.JsonNode
import com.sun.net.httpserver.HttpServer
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

fun fixture(name: String): String = checkNotNull(object {}.javaClass.getResourceAsStream("/fixtures/$name")) {
    "Missing fixture $name"
}.bufferedReader().use { it.readText().trim() }

class FixtureLlmServer : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val failingAnalysis = AtomicBoolean(false)
    private val preparationGate = AtomicReference<PreparationGate>()
    private val preparationFailures = AtomicInteger()
    val requests = CopyOnWriteArrayList<JsonNode>()
    val errors = CopyOnWriteArrayList<String>()
    val endpoint: String get() = "http://127.0.0.1:${server.address.port}/v1/chat/completions"

    init {
        server.createContext("/v1/chat/completions") { exchange ->
            try {
                check(exchange.requestMethod == "POST")
                check(exchange.requestHeaders.getFirst("Authorization") == "Bearer fixture-key")
                val payload = json.readTree(exchange.requestBody.use { it.readBytes() })
                check(payload.path("model").asText() == "fixture-model")
                val messages = payload.path("messages")
                check(messages.path(0).path("role").asText() == "system")
                val request = json.readTree(messages.path(1).path("content").asText())
                requests.add(request)
                val operation = request.path("operation").asText()
                val input = request.path("input")
                if (operation == "analyze" && failingAnalysis.compareAndSet(true, false)) {
                    exchange.sendResponseHeaders(503, -1)
                } else if (operation == "prepare" && preparationFailures.getAndUpdate { maxOf(0, it - 1) } > 0) {
                    exchange.sendResponseHeaders(503, -1)
                } else {
                    val body = when (operation) {
                        "prepare" -> {
                            preparationGate.getAndSet(null)?.let {
                                it.entered.countDown()
                                check(it.release.await(15, TimeUnit.SECONDS))
                            }
                            check(request == json.readTree(fixture("prepare.request.json")))
                            fixture("prepare.response.json")
                        }
                        "analyze" -> {
                            val knowledgeId = input.path("aspects").path(0).path("knowledgeItems").path(0).path("id").asText()
                            check(knowledgeId.isNotBlank())
                            val answer = input.path("answer").path("text").asText()
                            val file = when (answer) {
                                "An offset is a position." -> "analyze-first.response.json"
                                "It is the position of a record in a partition." -> "analyze-second.response.json"
                                else -> error("Unexpected answer")
                            }
                            fixture(file).replace("{{knowledgeId}}", knowledgeId)
                        }
                        "question" -> {
                            check(input.path("target").path("description").asText() == "Meaning of an offset")
                            fixture("question.response.json")
                        }
                        "grade" -> {
                            val id = input.path("aspects").path(0).path("knowledgeItems").path(0).path("id").asText()
                            val answers = input.path("evidenceAnswers")
                            val answer = checkNotNull(answers.firstOrNull { it.path("origin").asText() == "NEUTRAL_QUESTION" })
                            fixture("grade.response.json").replace("{{knowledgeId}}", id)
                                .replace("{{answerId}}", answer.path("id").asText())
                        }
                        else -> error("Unexpected operation $operation")
                    }
                    val wrapper = json.writeValueAsBytes(mapOf("choices" to listOf(mapOf("message" to mapOf("content" to body)))))
                    exchange.responseHeaders.set("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, wrapper.size.toLong())
                    exchange.responseBody.use { it.write(wrapper) }
                }
            } catch (e: Throwable) {
                errors.add(e.message ?: e.javaClass.simpleName)
                runCatching { exchange.sendResponseHeaders(500, -1) }
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    fun failNextAnalysis() {
        failingAnalysis.set(true)
    }

    fun delayPreparation() = PreparationGate().also { check(preparationGate.compareAndSet(null, it)) }

    fun failPreparations(count: Int) {
        preparationFailures.set(count)
    }

    class PreparationGate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    fun operations(): List<String> = requests.map { it.path("operation").asText() }

    override fun close() {
        server.stop(0)
    }
}
