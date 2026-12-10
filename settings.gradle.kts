pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FRIDAY"

include(":app")
include(":core-common")
include(":core-memory")
include(":core-tools")
include(":core-brain")
include(":core-voice")
include(":feature-vision")
include(":feature-notifications")
include(":feature-integrations")
