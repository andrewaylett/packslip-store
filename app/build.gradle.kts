import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.sonarqube.gradle.SonarExtension

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

// Set by the release workflow, as YYYY.MMDD.N: the Nth release of that day, counting from 1.
// Everything else, including any build made by hand, is a development build.
val releaseVersion = providers.gradleProperty("releaseVersion").orNull

/**
 * Android only installs an update whose code is no lower than the installed one's, so this is the
 * version's digits as YYYYMMDDNN. That stays under Android's limit of 2,100,000,000 until 2100.
 */
fun versionCodeOf(version: String): Int {
  val match =
    requireNotNull(Regex("""(20\d\d)\.([1-9]\d{2,3})\.([1-9]\d?)""").matchEntire(version)) {
      "releaseVersion must be YYYY.MMDD.N, with N from 1 to 99, but was '$version'"
    }
  val (year, monthAndDay, number) = match.destructured
  return (year + monthAndDay.padStart(4, '0') + number.padStart(2, '0')).toInt()
}

// Runs the device tests against the release build, which R8 may have taken too much out of.
val testMinified = providers.gradleProperty("testMinified").isPresent

android {
  namespace = "uk.aylett.packslip.store"
  compileSdk = 37

  defaultConfig {
    applicationId = "uk.aylett.packslip.store"
    // Android 12 is the first version that lets an installer update an app without asking.
    minSdk = 31
    targetSdk = 37
    versionCode = releaseVersion?.let(::versionCodeOf) ?: 1
    versionName = releaseVersion ?: "development"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  buildTypes {
    debug {
      enableAndroidTestCoverage = true
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (testMinified) {
        // Never the real key: this only has to be installable.
        signingConfig = signingConfigs.getByName("debug")
        proguardFile("proguard-rules-tested.pro")
        testProguardFile("proguard-rules-tests.pro")
      }
    }
  }
  if (testMinified) testBuildType = "release"

  testCoverage {
    jacocoVersion = libs.versions.jacoco.get()
  }

  buildFeatures {
    compose = true
  }

  packaging {
    resources {
      // Several libraries ship files under the same names. Nothing reads these on Android.
      excludes += listOf("META-INF/DEPENDENCIES", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
      // Bouncy Castle's licence has to go wherever its code does.
      merges += "META-INF/LICENSE.md"
      // From two versions of a client that only fetches trusted roots, which we do not do.
      pickFirsts += "mozilla/public-suffix-list.txt"
    }
  }

  sourceSets {
    named("androidTest") {
      resources.srcDir("../packslip/src/test/resources")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

// We have no lock files: see the root project.
configurations.configureEach {
  resolutionStrategy.failOnNonReproducibleResolution()
}

// Sigstore's library needs the full version of Protobuf, which has everything that is in this one.
configurations.androidTestImplementation {
  exclude(group = "com.google.protobuf", module = "protobuf-lite")
  exclude(group = "com.google.protobuf", module = "protobuf-javalite")
}

// Apps for the tests to install.
val fixtures = configurations.dependencyScope("fixtures")
val fixtureApks =
  configurations.resolvable("fixtureApks") {
    extendsFrom(fixtures.get())
  }

dependencies {
  add(fixtures.name, project(path = ":fixture", configuration = "apks"))

  implementation(project(":packslip"))

  implementation(libs.bouncycastle.provider)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)

  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.material3)
  implementation(libs.compose.ui.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)

  debugImplementation(libs.compose.ui.test.manifest)

  androidTestImplementation(platform(libs.compose.bom))
  androidTestImplementation(libs.compose.ui.test.junit4)
  androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.androidx.test.runner)
  // Compose asks for an older one, which does not work on Android 17.
  androidTestImplementation(libs.androidx.test.espresso.core)
}

extensions.configure<SonarExtension> {
  properties {
    // Most of this module needs a device to test it, so its coverage comes from one.
    property(
      "sonar.coverage.jacoco.xmlReportPaths",
      layout.buildDirectory
        .file("reports/coverage/androidTest/debug/connected/report.xml")
        .get()
        .asFile.path,
    )
  }
}

/**
 * Sigstore's library calls `String.lines()`, which Android only has from version 14, and which
 * desugaring does not supply. This calls our own instead.
 */
abstract class ReplaceStringLines : AsmClassVisitorFactory<InstrumentationParameters.None> {
  override fun isInstrumentable(classData: ClassData) =
    classData.className.startsWith("dev.sigstore.")

  override fun createClassVisitor(
    classContext: ClassContext,
    nextClassVisitor: ClassVisitor,
  ): ClassVisitor = StringLinesReplacer(nextClassVisitor)
}

class StringLinesReplacer(
  next: ClassVisitor,
) : ClassVisitor(Opcodes.ASM9, next) {
  override fun visitMethod(
    access: Int,
    name: String?,
    descriptor: String?,
    signature: String?,
    exceptions: Array<out String>?,
  ): MethodVisitor =
    object : MethodVisitor(
      Opcodes.ASM9,
      super.visitMethod(access, name, descriptor, signature, exceptions),
    ) {
      override fun visitMethodInsn(
        opcode: Int,
        owner: String,
        name: String,
        descriptor: String,
        isInterface: Boolean,
      ) {
        if (owner == "java/lang/String" && name == "lines") {
          super.visitMethodInsn(
            Opcodes.INVOKESTATIC,
            "uk/aylett/packslip/store/MissingFromAndroid",
            "lines",
            "(Ljava/lang/String;)Ljava/util/stream/Stream;",
            false,
          )
        } else {
          super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
        }
      }
    }
}

/** Puts APKs where Android's plugin can find them. */
abstract class CollectApks
  @Inject
  constructor(
    private val files: FileSystemOperations,
  ) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val builds: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun collect() {
      files.sync {
        from(builds.asFileTree.matching { include("*.apk") })
        into(assets)
      }
    }
  }

androidComponents {
  onVariants { variant ->
    variant.androidTest?.let { test ->
      val collect =
        tasks.register<CollectApks>("collect${test.name.replaceFirstChar(Char::uppercase)}Apks") {
          builds.from(fixtureApks)
        }
      test.sources.assets?.addGeneratedSourceDirectory(collect, CollectApks::assets)
    }
    variant.instrumentation.transformClassesWith(
      ReplaceStringLines::class.java,
      InstrumentationScope.ALL,
    ) {}
  }
}
