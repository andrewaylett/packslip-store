plugins {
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
