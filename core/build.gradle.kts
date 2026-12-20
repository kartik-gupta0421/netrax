plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    // Integration tests that need ffmpeg/mediamtx skip themselves when the tools are missing.
    systemProperty("netrax.tmp", layout.buildDirectory.dir("test-tmp").get().asFile.absolutePath)
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Small command-line recorder for testing against a real or simulated camera from a PC.
tasks.register<JavaExec>("recordCli") {
    group = "netrax"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.netrax.core.cli.RecordCliKt")
    args = (project.findProperty("cliArgs") as String? ?: "").split(" ").filter { it.isNotBlank() }
}
