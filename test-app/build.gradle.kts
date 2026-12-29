import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    java
    kotlin("jvm")
}

val agentVersion: String by project
val coroutinesVersion: String by project

dependencies {
    implementation("io.opentelemetry.instrumentation:opentelemetry-instrumentation-annotations:$agentVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
}

java { targetCompatibility = JavaVersion.VERSION_17; sourceCompatibility = JavaVersion.VERSION_17 }
kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        moduleName = "test_app" // entra no nome das funções internal
    }
}

// Agente mínimo que só expõe o Instrumentation, para testar retransformação.
tasks.register<Jar>("retransformAgentJar") {
    archiveFileName = "retransform-agent.jar"
    from(sourceSets.main.get().output) { include("app/RetransformAgent*") }
    manifest { attributes("Premain-Class" to "app.RetransformAgent", "Can-Retransform-Classes" to "true") }
}
