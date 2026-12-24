plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.sonarqube)
  alias(libs.plugins.spotless)
  id("eu.aylett.conventions.ide-support") version "0.7.1"
}

sonar {
  properties {
    // Sonar wants dependency locking. Renovate does not keep lock files current, so each module
    // instead refuses to resolve a version that could change between builds.
    property("sonar.issue.ignore.multicriteria", "locking")
    property("sonar.issue.ignore.multicriteria.locking.ruleKey", "text:S8569")
    property("sonar.issue.ignore.multicriteria.locking.resourceKey", "**/*.gradle.kts")
  }
}

spotless {
  kotlin {
    target("**/src/**/*.kt")
    ktlint()
      // Compose names composable functions in PascalCase, which the standard naming rule would
      // otherwise flag on every screen and dialog. Set here rather than in .editorconfig because
      // Spotless does not pick the project's .editorconfig up for this step.
      .editorConfigOverride(
        mapOf("ktlint_function_naming_ignore_when_annotated_with" to "Composable"),
      )
    licenseHeaderFile(rootProject.file("config/license-header.txt"))
  }
  kotlinGradle {
    target("**/*.gradle.kts")
    ktlint()
  }
}
