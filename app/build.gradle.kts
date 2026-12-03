plugins {
    application
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":grpc-contracts"))
    implementation(libs.grpc.netty)
    implementation(libs.kafka.clients)
    testImplementation(project(":ai-service"))
    testImplementation(libs.testcontainers.kafka)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.serialization.jackson)
    implementation(libs.jackson.kotlin)
    implementation(libs.jackson.jsr310)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.java.jwt)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.logback.classic)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.postgresql)
    implementation(project(":notes"))
    implementation(project(":assessment"))
    implementation(project(":scheduling"))
    implementation(project(":users"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

application {
    mainClass.set("io.github.emiliyav.mindtrace.app.MainKt")
    applicationName = "app"
}
