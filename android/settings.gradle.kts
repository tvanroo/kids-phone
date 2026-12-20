pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google.*")
                includeGroupByRegex("androidx[.].*")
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
        mavenCentral()
    }
}
rootProject.name = "KidsPhone"
include(":agent", ":launcher")
