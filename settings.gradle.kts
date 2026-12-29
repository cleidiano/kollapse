pluginManagement {
    val kotlinVersion: String by settings
    plugins { kotlin("jvm") version kotlinVersion }
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

rootProject.name = "kollapse"
include("test-app")
