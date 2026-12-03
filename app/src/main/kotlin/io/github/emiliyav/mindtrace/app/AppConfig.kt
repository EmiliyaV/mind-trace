package io.github.emiliyav.mindtrace.app

data class AppConfig(
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val poolSize: Int,
    val jwtSecret: String,
    val port: Int,
    val aiTarget: String,
    val speechTarget: String,
    val kafkaBrokers: String,
    val aiTimeoutSeconds: Long = 65,
    val speechTimeoutSeconds: Long = 120,
) {
    override fun toString() = "AppConfig(port=$port, poolSize=$poolSize)"

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): AppConfig {
            fun optional(name: String) = env[name]?.takeIf { it.isNotBlank() }
            fun required(name: String) = requireNotNull(optional(name)) { "Missing environment variable $name" }
            return AppConfig(
                required("DB_URL"), required("DB_USER"), required("DB_PASSWORD"),
                (optional("DB_POOL_SIZE") ?: "8").toInt().also { require(it in 2..32) },
                required("JWT_SECRET"), (optional("APP_PORT") ?: "8080").toInt().also { require(it in 1..65535) },
                optional("AI_TARGET") ?: "localhost:9090",
                optional("SPEECH_TARGET") ?: "localhost:9091",
                optional("KAFKA_BOOTSTRAP_SERVERS") ?: "localhost:9092",
                (optional("AI_TIMEOUT_SECONDS") ?: "65").toLong().also { require(it in 1..250) },
                (optional("SPEECH_TIMEOUT_SECONDS") ?: "120").toLong().also { require(it in 1..240) },
            )
        }
    }
}
