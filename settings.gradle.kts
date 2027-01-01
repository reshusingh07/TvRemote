rootProject.name = "TvRemote"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":app", ":tv-core", ":tv-androidtv", ":tv-appletv", ":tv-firetv")
