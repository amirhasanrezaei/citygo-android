pluginManagement {
    repositories {
        providers.gradleProperty("citygoGoogleMirror").orNull?.let { mirror ->
            maven(mirror) { content { includeGroupByRegex("com\\.android(\\..*)?"); includeGroupByRegex("androidx\\..*"); includeGroupByRegex("com\\.google\\.testing(\\..*)?") } }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        providers.gradleProperty("citygoGoogleMirror").orNull?.let { mirror ->
            maven(mirror) {
                content {
                    includeGroupByRegex("androidx\\..*")
                    includeGroupByRegex("com\\.android(\\..*)?")
                    includeGroupByRegex("com\\.google\\.(android|firebase|testing)(\\..*)?")
                }
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "CityGo"
include(":app")
