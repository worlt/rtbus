pluginManagement {
    // 约定插件：trackr.android.application / trackr.kmp.library / trackr.kmp.compose / trackr.kmp.feature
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
    }
}

rootProject.name = "RTBus"
include(":androidApp")
include(":core:designsystem")
include(":core:model")
include(":core:domain")
include(":core:testing")
include(":core:navigation")
include(":core:network")
include(":core:data")
include(":core:database")
include(":core:datastore")

include(":core:ui")
include(":feature:bus")
include(":feature:search")
include(":feature:stop")
include(":feature:line")
include(":feature:route")
include(":feature:favorites")
include(":feature:me")
include(":composeApp")

include(":baselineprofile")
