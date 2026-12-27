pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google.*")
                includeGroupByRegex("androidx[.].*")
            }
        }
        // Hosted runners can hit Central's per-IP rate limit on transitive artifacts too.
        // Keep Google's Android repository first and direct Central as the fallback.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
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
        // Hosted runners can hit Central's per-IP rate limit on transitive artifacts too.
        // Keep Google's Android repository first and direct Central as the fallback.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}
rootProject.name = "KidsPhone"
include(":agent", ":launcher", ":app")
// Instrumentation input only. Never included in preview or release packages.
if (providers.gradleProperty("withInstallFixture").isPresent) include(":fixture")
// A non-interactive visibility marker for disposable emulators only.
if (providers.gradleProperty("withWindowMarker").isPresent) include(":overlaytest")
