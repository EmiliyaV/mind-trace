plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ktlint) apply false
}

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
        filter { exclude { it.file.toPath().startsWith(layout.buildDirectory.get().asFile.toPath()) } }
    }
}

allprojects {
    group = "io.github.emiliyav.mindtrace"
    version = "0.1.0-SNAPSHOT"
}
