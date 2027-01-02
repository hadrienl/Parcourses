pluginManagement {
    includeBuild("build-logic")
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
            content { includeGroup("cz.adaptech.tesseract4android") }
        }
    }
}

rootProject.name = "Parcourses"

include(":app")
include(":core:model", ":core:sorting", ":core:categorizer")
include(":core:database", ":core:network", ":core:data", ":core:location", ":core:designsystem")
include(":core:dictation")
include(":feature:onboarding", ":feature:lists", ":feature:storepicker", ":feature:shopping")
include(":baselineprofile")
