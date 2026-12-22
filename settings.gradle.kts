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

rootProject.name = "web-video-caster-free"

include(
    ":app-mobile",
    ":app-tv",
    ":core:adblock",
    ":core:sniff",
    ":core:playlist",
    ":core:cast",
    ":core:proxy",
    ":core:common",
)
