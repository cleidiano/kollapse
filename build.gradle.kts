plugins { java }

group = "dedup"
version = "0.1.0"

val agentVersion: String by project

val agent: Configuration by configurations.creating { isTransitive = false }

dependencies {
    // Fornecidas pelo agente em tempo de execução. Byte Buddy traz o ASM.
    val apiVersion = if (agentVersion == "latest.release") agentVersion else "$agentVersion-alpha"
    compileOnly("io.opentelemetry.javaagent:opentelemetry-javaagent-extension-api:$apiVersion")

    agent("io.opentelemetry.javaagent:opentelemetry-javaagent:$agentVersion")

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testImplementation("io.opentelemetry.proto:opentelemetry-proto:1.9.0-alpha")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.compileJava { options.compilerArgs.add("-Xlint:-options") }
tasks.compileTestJava { options.release = 17 }
configurations.testCompileClasspath { attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17) }
configurations.testRuntimeClasspath { attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17) }

val testAppRuntime: Configuration by configurations.creating

dependencies { testAppRuntime(project(":test-app")) }

tasks.test {
    useJUnitPlatform()
    val extensionJar = tasks.jar.flatMap { it.archiveFile }
    val agentFiles: FileCollection = agent
    val appClasspath: FileCollection = testAppRuntime
    val retransformJar = project(":test-app").layout.buildDirectory.file("libs/retransform-agent.jar")
    inputs.file(extensionJar)
    providers.gradleProperty("agentJar").orNull?.let { inputs.file(it) }
    inputs.files(agentFiles, appClasspath)
    dependsOn(":test-app:retransformAgentJar")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        // -PagentJar=/caminho/opentelemetry-javaagent.jar testa um agente ainda não publicado.
        val agentJar = providers.gradleProperty("agentJar").orNull ?: agentFiles.singleFile.path
        listOf(
            "-Dkollapse.agent=$agentJar",
            "-Dkollapse.extension=${extensionJar.get().asFile}",
            "-Dkollapse.appClasspath=${appClasspath.asPath}",
            "-Dkollapse.retransformAgent=${retransformJar.get().asFile}",
        )
    })
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
