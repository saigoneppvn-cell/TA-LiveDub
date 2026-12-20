pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Xposed API is published from the official Xposed Maven repository.
        maven { url = uri("https://api.xposed.info/") }
    }
}

rootProject.name = "TA-LiveDub"
include(":app")
