package io.github.emiliyav.mindtrace.app

import io.github.emiliyav.mindtrace.app.infrastructure.persistence.database
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.migrate
import io.github.emiliyav.mindtrace.app.presentation.api
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CountDownLatch

fun main(args: Array<String>) {
    if (args.singleOrNull() == "healthcheck") {
        val port = System.getenv("APP_PORT") ?: "8080"
        HttpClient.newHttpClient().use { client ->
            val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/health"))
                .timeout(Duration.ofSeconds(3)).build()
            check(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200)
        }
        return
    }

    val config = AppConfig.fromEnvironment()
    val stopped = CountDownLatch(1)
    database(config.databaseUrl, config.databaseUser, config.databasePassword, config.poolSize).use { source ->
        migrate(source)
        val dependencies = components(config, source)
        val server = embeddedServer(Netty, host = "0.0.0.0", port = config.port) { api(dependencies) }
        val shutdown = Thread {
            dependencies.stopAccepting()
            try {
                server.stop(1_000, 15_000)
            } finally {
                try {
                    dependencies.close()
                    source.close()
                } finally {
                    stopped.countDown()
                }
            }
        }
        try {
            server.start()
            Runtime.getRuntime().addShutdownHook(shutdown)
            stopped.await()
        } catch (e: Throwable) {
            dependencies.close()
            throw e
        }
    }
}
