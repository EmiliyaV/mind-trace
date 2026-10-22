package io.github.emiliyav.mindtrace.app

import io.github.emiliyav.mindtrace.app.infrastructure.persistence.database
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.migrate
import io.github.emiliyav.mindtrace.app.presentation.api
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

fun main() {
    val config = AppConfig.fromEnvironment()
    val source = database(config.databaseUrl, config.databaseUser, config.databasePassword, config.poolSize)
    try {
        migrate(source)
        val dependencies = components(config, source)
        val server = embeddedServer(Netty, host = "0.0.0.0", port = config.port) { api(dependencies) }
        Runtime.getRuntime().addShutdownHook(Thread {
            try {
                server.stop(1000, 15_000)
            } finally {
                source.close()
            }
        })
        server.start(wait = true)
    } catch (e: Throwable) {
        source.close()
        throw e
    }
}
