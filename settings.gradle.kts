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
    }
}

rootProject.name = "o9"

// The Nine suite's core and :update (the look chosen in the phone's first-time setup), from the
// nine-core submodule (git clone --recursive, or git submodule update --init).
include(":core")
project(":core").projectDir = file("nine-core/core")
include(":update")
project(":update").projectDir = file("nine-core/update")

include(":app")
