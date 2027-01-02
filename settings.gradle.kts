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
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.nuitsjp.muse-gadget-android")
                includeModule("com.github.nuitsjp", "echo-muse-custom-wake")
            }
        }
    }
}

rootProject.name = "echo-muse"
include(":app")
