// Pith's text engine in plain Kotlin: no Android code, so its tests run on any JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.test {
    // The same fixtures the Mac version writes with `CoreChecks --fixtures fixtures`.
    systemProperty("pith.fixtures", rootProject.projectDir.resolve("../fixtures").canonicalPath)
    maxHeapSize = "1g"
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
