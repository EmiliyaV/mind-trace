package io.mindtrace.client

import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.TimeZone
import kotlinx.coroutines.*

actual fun uuid() = UUID.randomUUID().toString()
actual fun zone() = TimeZone.getDefault().id

actual suspend fun request(url: String, method: String, token: String, body: String?, clip: Clip?): String =
    withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = if (clip == null) 90000 else 200000
            connection.requestMethod = method
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null || clip != null) {
                val bytes = clip?.bytes ?: requireNotNull(body).toByteArray()
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", clip?.type ?: "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw ApiError(code)
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
