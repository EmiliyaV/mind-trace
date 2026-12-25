package io.mindtrace.client

import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.TimeZone
import kotlinx.coroutines.*

actual fun uuid() = UUID.randomUUID().toString()
actual fun zone() = TimeZone.getDefault().id

actual suspend fun request(url: String, method: String, token: String, body: String?): String =
    withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = 90000
            connection.requestMethod = method
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw ApiError(code)
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
