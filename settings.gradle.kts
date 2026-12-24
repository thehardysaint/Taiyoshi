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

rootProject.name = "Taiyoshi"

// Core infrastructure
include(":core:common")
include(":core:designsystem")
include(":core:database")
include(":core:network")
include(":core:preferences")
include(":core:security")

// Domain
include(":domain:extensions")
include(":domain:repositories")
include(":domain:compatibility")
include(":domain:updates")
include(":domain:creator")

// Data layer
include(":data")

// Features
include(":feature:home")
include(":feature:explore")
include(":feature:installed")
include(":feature:updates")
include(":feature:repositories")
include(":feature:creator")
include(":feature:settings")

// Application
include(":app")

// Rust native engine build logic (convention plugin)
includeBuild("build-engine")
