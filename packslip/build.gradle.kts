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
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.kotlinx.serialization.json)
  testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
  useJUnitPlatform()
}
