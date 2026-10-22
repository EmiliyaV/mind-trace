package io.github.emiliyav.mindtrace.app.application

interface TransactionRunner {
    suspend fun <T> execute(block: () -> T): T
}
