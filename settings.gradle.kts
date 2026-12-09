pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
// Lets Gradle provision the JDK 17 toolchain of :core:domain when it is not installed locally.
plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "AportIQ"
include(":app", ":core:domain", ":core:data")
