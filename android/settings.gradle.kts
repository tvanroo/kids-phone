pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google.*")
                includeGroupByRegex("androidx[.].*")
            }
        }
        // Hosted runners occasionally lose access to Central. Use its Google
        // mirror for Kotlin first, with the same fixed coordinates.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/") {
                content { includeGroupByRegex("org[.]jetbrains.*") }
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "org.jetbrains.kotlin.plugin.compose") {
                // Use the implementation module directly, avoiding a separate plugin marker lookup.
                useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${requested.version ?: "2.3.21"}")
            }
        }
    }
}
dependencyResolutionManagement {
    repositories {
        google { content { excludeGroupByRegex("org[.]jetbrains.*") } }
        // Hosted runners occasionally lose access to Central. Use its Google
        // mirror for Kotlin first, with the same fixed coordinates.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/") {
                content { includeGroupByRegex("org[.]jetbrains.*") }
            }
        }
        mavenCentral()
    }
}
rootProject.name = "KidsPhone"
include(":agent", ":launcher")
// Instrumentation input only. Never included in preview or release packages.
if (providers.gradleProperty("withInstallFixture").isPresent) include(":fixture")
