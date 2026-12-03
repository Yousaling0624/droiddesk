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
        // LSPosed legacy Xposed API (compileOnly)
        maven { url = uri("https://api.xposed.info/") }
    }
}

rootProject.name = "DroidDesk"
include(":app")
include(":privileged")
