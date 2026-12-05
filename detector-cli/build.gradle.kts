import org.gradle.api.tasks.JavaExec

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":detector-core"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass.set("com.keyvee.cli.MainKt")
}

tasks.named<JavaExec>("run") {
    // Make CLI paths in README and examples relative to the repository root.
    workingDir = rootProject.projectDir
}

tasks.test {
    useJUnitPlatform()
}
