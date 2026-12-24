plugins {
  jacoco
  alias(libs.plugins.kotlin.jvm)
}

kotlin {
  explicitApi()
  compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
  }
}

tasks.withType<JavaCompile>().configureEach {
  options.release = 17
}

// We have no lock files: see the root project.
configurations.configureEach {
  resolutionStrategy.failOnNonReproducibleResolution()
}

dependencies {
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.bouncycastle.provider)
  implementation(libs.sigstore.java) {
    // Only needed for signing, which we never do, and large.
    exclude(group = "com.google.oauth-client")
    exclude(group = "io.grpc", module = "grpc-netty-shaded")
  }

  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
  useJUnitPlatform()
}

jacoco {
  toolVersion = libs.versions.jacoco.get()
}

tasks.jacocoTestReport {
  // Gradle does not do this for us: without it, the report is skipped.
  dependsOn(tasks.test)
  reports {
    // Sonar reads only the XML.
    xml.required = true
  }
}
