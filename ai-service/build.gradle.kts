plugins {
    application
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":grpc-contracts"))
    implementation(project(":notes"))
    implementation(project(":assessment"))
    implementation(libs.grpc.netty)
    implementation(libs.grpc.services)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.jackson.kotlin)
    implementation(libs.jackson.jsr310)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass.set("io.github.emiliyav.mindtrace.ai.MainKt")
}
