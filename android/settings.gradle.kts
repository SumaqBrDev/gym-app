pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "gym-android"

include(":app")
include(":core:network")
include(":core:auth")
include(":core:designsystem")
include(":core:i18n")
include(":core:analytics")
include(":core:data")
include(":feature:home")
include(":feature:training")
include(":feature:progress")
include(":feature:body")
include(":feature:programs")
include(":feature:trainer")
include(":feature:exercise")
