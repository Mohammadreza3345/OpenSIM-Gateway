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

rootProject.name = "OpenSIM-Gateway"

include(":app")
include(":core:common")
include(":core:models")
include(":core:database")
include(":core:security")
include(":telephony")
include(":gateway")
