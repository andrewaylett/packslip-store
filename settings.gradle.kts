@file:Suppress("UnstableApiUsage")

pluginManagement {
  repositories {
    google()
    // Before Maven Central, which often refuses GitHub's runners. Gradle gives up when a repository
    // fails, rather than trying the next.
    gradlePluginPortal()
    mavenCentral()
  }
}

dependencyResolutionManagement {
  repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "packslip-store"

include(":packslip")
include(":app")
include(":fixture")
