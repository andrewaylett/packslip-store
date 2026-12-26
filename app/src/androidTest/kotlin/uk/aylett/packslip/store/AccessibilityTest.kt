/*
 * Copyright 2026 Andrew Aylett
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package uk.aylett.packslip.store

import android.os.ParcelFileDescriptor.AutoCloseInputStream
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.junit.runners.Parameterized.Parameters
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.TrustChange
import uk.aylett.packslip.store.ui.theme.PackslipStoreTheme
import java.time.Instant

/**
 * Has Google's accessibility checks look at what is really on the screen. They cover contrast, the
 * size of buttons, and missing labels.
 */
@RunWith(Parameterized::class)
class AccessibilityTest(
  private val night: String,
) {
  @get:Rule(order = 0)
  val nightMode =
    object : ExternalResource() {
      override fun before() = setNight(night)

      override fun after() = setNight("no")
    }

  @get:Rule(order = 1)
  val compose = createAndroidComposeRule<MainActivity>()

  @Before
  fun enableChecks() {
    compose.enableAccessibilityChecks(
      AccessibilityValidator()
        .setRunChecksFromRootView(true)
        .setCaptureScreenshots(true)
        .setThrowExceptionFor(AccessibilityCheckResultType.WARNING),
    )
  }

  @Test
  fun addingAProject() {
    check()
    compose.onNode(hasSetTextAction()).performTextInput("owner/repo")
    check()
  }

  @Test
  fun everyStatus() {
    val available =
      ReleaseStatus.Available(
        release("1.1.0", signedAt = Instant.now()),
        apk,
        "owner/repo recommends 2.0.0, but that has nothing for this device",
        setOf(TrustChange.SIGNER),
      )
    compose.runOnUiThread {
      compose.activity.setContent {
        PackslipStoreTheme {
          TrackedProjectsScreen(
            listOf(
              ReleaseStatus.Unknown,
              ReleaseStatus.Checking,
              available,
              ReleaseStatus.Installing(available),
              ReleaseStatus.UpToDate,
              ReleaseStatus.Failed("There is no repository for it"),
            ).mapIndexed { index, status ->
              TrackedProject(
                ProjectReference.parse("owner/repo$index"),
                installed("1.0.0"),
                status,
                // Both ways that the switch can look
                automaticUpdates = index % 2 == 0,
              )
            },
            onAdd = {},
            onRemove = {},
            onCheck = {},
            onInstall = {},
            onRefresh = {},
            onSetAutomaticUpdates = { _, _ -> },
          )
        }
      }
    }
    check()
  }

  private fun check() {
    compose.waitForIdle()
    compose.onRoot().tryPerformAccessibilityChecks()
  }

  private fun setNight(night: String) {
    val output =
      InstrumentationRegistry
        .getInstrumentation()
        .uiAutomation
        .executeShellCommand("cmd uimode night $night")
    AutoCloseInputStream(output).use { it.readBytes() }
  }

  companion object {
    @JvmStatic
    @Parameters(name = "night: {0}")
    fun nights() = listOf("no", "yes")
  }
}
