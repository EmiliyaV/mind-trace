package io.github.emiliyav.mindtrace.app.infrastructure.security

import io.github.emiliyav.mindtrace.users.application.port.PasswordHasher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Pbkdf2PasswordHasher(private val iterations: Int = 600_000) : PasswordHasher {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()
    private val dummySalt = ByteArray(16).also(random::nextBytes)

    init {
        require(iterations >= 600_000)
    }

    override suspend fun hash(password: String): String = withContext(Dispatchers.Default) {
        val salt = ByteArray(16).also(random::nextBytes)
        val hash = derive(password, salt, iterations)
        listOf("pbkdf2-sha256", iterations.toString(), encoder.encodeToString(salt), encoder.encodeToString(hash)).joinToString(":")
    }

    override suspend fun verify(password: String, storedHash: String?): Boolean = withContext(Dispatchers.Default) {
        val parts = storedHash?.split(':')
        if (parts == null || parts.size != 4 || parts[0] != "pbkdf2-sha256") {
            derive(password, dummySalt, iterations)
            return@withContext false
        }
        val count = parts[1].toIntOrNull()?.takeIf { it in 600_000..2_000_000 } ?: return@withContext false
        val salt = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: return@withContext false
        val expected = runCatching { decoder.decode(parts[3]) }.getOrNull() ?: return@withContext false
        if (salt.size != 16 || expected.size != 32) return@withContext false
        MessageDigest.isEqual(expected, derive(password, salt, count))
    }

    private fun derive(password: String, salt: ByteArray, count: Int): ByteArray {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, count, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
