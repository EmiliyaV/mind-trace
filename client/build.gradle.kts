import java.net.URI
import java.util.Properties

plugins {
    kotlin("multiplatform") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("org.jetbrains.compose") version "1.8.2"
    id("com.android.application") version "8.9.2"
}

kotlin {
    androidTarget()
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            implementation(compose.material3)
            implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.10.1")
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
            }
        }
    }
}
val localSettings = Properties()
val localFile = file("local.properties")
if (localFile.exists()) localFile.inputStream().use { localSettings.load(it) }
val apiUrl = providers.gradleProperty("mindTraceApi")
    .orElse(localSettings.getProperty("mindTraceApi", "http://127.0.0.1:8080")).get()
val endpoint = URI(apiUrl)
require(endpoint.scheme in listOf("https", "http") && endpoint.host != null &&
    endpoint.path in listOf("", "/") && endpoint.port in -1..65535 && endpoint.port != 0 &&
    endpoint.userInfo == null && endpoint.query == null && endpoint.fragment == null &&
    !endpoint.authority.endsWith(":")) { "Invalid mindTraceApi URL" }

tasks.withType<JavaExec>().configureEach {
    systemProperty("mindTraceApi", apiUrl)
}

android {
    buildFeatures { buildConfig = true }

    namespace = "io.mindtrace.client"
    compileSdk = 35
    defaultConfig {
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
compose.desktop.application { mainClass = "io.mindtrace.client.MainKt" }

kotlin.sourceSets.named("androidMain") { kotlin.srcDir("src/jvmShared") }
kotlin.sourceSets.named("desktopMain") { kotlin.srcDir("src/jvmShared") }

compose.desktop.application.nativeDistributions {
    packageName = "MindTrace"
    modules("java.desktop", "java.logging", "java.management", "jdk.crypto.ec", "jdk.unsupported", "jdk.accessibility")
}
