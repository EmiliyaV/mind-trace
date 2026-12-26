package io.mindtrace.client

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.net.URI
import kotlinx.coroutines.*

actual fun validHost(value: String): Boolean = runCatching {
    val uri = URI(value.trim())
    uri.scheme in setOf("http", "https") && uri.host != null &&
        uri.userInfo == null && uri.query == null && uri.fragment == null &&
        uri.path in setOf("", "/") && !uri.authority.endsWith(":") &&
        (uri.port == -1 || uri.port in 1..65535)
}.getOrDefault(false)

fun readAudio(stream: InputStream, type: String): Clip = stream.use {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = it.read(buffer)
        if (n < 0) break
        require(bytes.size() + n <= 20 * 1024 * 1024)
        bytes.write(buffer, 0, n)
    }
    require(bytes.size() > 0 && type.startsWith("audio/"))
    Clip(bytes.toByteArray(), type)
}

// Mono PCM, 16 kHz, signed 16-bit little endian. Keep recordings in memory.
suspend fun capture(model: Model, read: (ByteArray) -> Int): Clip {
    val pcm = ByteArrayOutputStream()
    val buffer = ByteArray(3200)
    while (model.recording && pcm.size() < 32000 * 600) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        check(count > 0)
        pcm.write(buffer, 0, count)
        model.seconds = pcm.size() / 32000
    }
    require(pcm.size() >= 8000)
    val wave = ByteBuffer.allocate(44 + pcm.size()).order(ByteOrder.LITTLE_ENDIAN)
    wave.put("RIFF".toByteArray()).putInt(36 + pcm.size()).put("WAVEfmt ".toByteArray())
    wave.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
    wave.put("data".toByteArray()).putInt(pcm.size()).put(pcm.toByteArray())
    return Clip(wave.array(), "audio/wav")
}
