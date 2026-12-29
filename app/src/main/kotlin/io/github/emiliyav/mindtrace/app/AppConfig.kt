package io.github.emiliyav.mindtrace.app

data class AppConfig(
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val poolSize: Int,
    val jwtSecret: String,
    val port: Int,
    val llmEndpoint: String?,
    val llmKey: String?,
    val llmModel: String?,
    val llmTimeoutSeconds: Long
) {
    override fun toString() = "AppConfig(port=$port, poolSize=$poolSize, llmConfigured=${!llmKey.isNullOrBlank()})"

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): AppConfig {
            fun optional(name: String) = env[name]?.takeIf { it.isNotBlank() }
            fun required(name: String) = requireNotNull(optional(name)) { "Missing environment variable $name" }
            return AppConfig(
                required("DB_URL"), required("DB_USER"), required("DB_PASSWORD"),
                (optional("DB_POOL_SIZE") ?: "8").toInt().also { require(it in 2..32) },
                required("JWT_SECRET"), (optional("APP_PORT") ?: "8080").toInt().also { require(it in 1..65535) },
                optional("LLM_ENDPOINT"), optional("LLM_API_KEY"), optional("LLM_MODEL"),
                (optional("LLM_TIMEOUT_SECONDS") ?: "60").toLong().also { require(it in 1..240) }
            )
        }
    }
}
