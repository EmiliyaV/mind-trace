package io.github.emiliyav.mindtrace.assessment.application.port

fun interface AudioTranscriber {
    suspend fun transcribe(audio: ByteArray, contentType: String): String
}
