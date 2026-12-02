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
        // GeckoView (SDM engine)
        maven("https://maven.mozilla.org/maven2/")
    }
}

rootProject.name = "SDMPlus"
include(":app")
