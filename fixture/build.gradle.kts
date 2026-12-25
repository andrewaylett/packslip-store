import com.android.build.api.artifact.SingleArtifact
import org.sonarqube.gradle.SonarExtension

// Empty apps, for the tests in `:app` to install.

plugins {
  alias(libs.plugins.android.application)
}

android {
  namespace = "uk.aylett.packslip.fixture"
  compileSdk = 37
  enableKotlin = false

  defaultConfig {
    minSdk = 31
    // Android only lets us update an app without asking if this is recent.
    targetSdk = 37
    versionCode = 1
    versionName = "1"
  }

  flavorDimensions += "package"
  productFlavors {
    register("plain") {
      applicationId = "uk.aylett.packslip.fixture"
    }
    // An app that comes with Android, so is signed by somebody else.
    register("conflicting") {
      applicationId = "com.android.htmlviewer"
      // Otherwise Android could refuse it for being too old, before looking at who signed it.
      versionCode = 2_000_000_000
    }
  }
}

// We have no lock files: see the root project.
configurations.configureEach {
  resolutionStrategy.failOnNonReproducibleResolution()
}

val apks = configurations.consumable("apks")

androidComponents {
  beforeVariants(selector().withBuildType("release")) { it.enable = false }
  onVariants { variant ->
    apks.configure { outgoing.artifact(variant.artifacts.get(SingleArtifact.APK)) }
  }
}

// There is no code here to analyse.
extensions.configure<SonarExtension> {
  isSkipProject = true
}
