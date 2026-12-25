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

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Looks at the app from outside, so that it also works on a build without Compose's test hooks. */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()

  /** Compose does not answer Android's own search for text, so this looks at everything. */
  private fun textOnScreen(): List<String> {
    fun textOf(node: AccessibilityNodeInfo?): List<String> =
      if (node == null) {
        emptyList()
      } else {
        listOfNotNull(node.text?.toString()) +
          (0 until node.childCount).flatMap { textOf(node.getChild(it)) }
      }
    return textOf(instrumentation.uiAutomation.rootInActiveWindow)
  }

  private fun waitForText(expected: (String) -> Boolean) {
    val deadline = SystemClock.uptimeMillis() + 20_000
    var text = textOnScreen()
    while (text.none(expected) && SystemClock.uptimeMillis() < deadline) {
      SystemClock.sleep(200)
      text = textOnScreen()
    }
    assertTrue("Only found $text", text.any(expected))
  }

  /** As a browser does when the user taps a link. */
  private fun linkTo(uri: String) =
    Intent(Intent.ACTION_VIEW, Uri.parse(uri))
      .addCategory(Intent.CATEGORY_BROWSABLE)
      .setPackage(instrumentation.targetContext.packageName)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  private fun withActivity(
    intent: Intent,
    block: (Activity) -> Unit,
  ) {
    val activity = instrumentation.startActivitySync(intent)
    try {
      block(activity)
    } finally {
      instrumentation.runOnMainSync(activity::finish)
    }
  }

  private fun launch() =
    Intent(instrumentation.targetContext, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  @Test
  fun opens() = withActivity(launch()) { waitForText { it == "Add" } }

  @Test
  fun opensFromALink() =
    withActivity(linkTo("packslip:owner/repo%401.2")) {
      waitForText { it == "packslip:owner/repo@1.2" }
    }

  @Test
  fun takesALinkWhenAlreadyOpen() =
    withActivity(launch()) { opened ->
      waitForText { it == "Add" }
      // This also hears when Android goes back to a screen that is already there.
      val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
      try {
        instrumentation.targetContext.startActivity(linkTo("packslip:tool.example.com"))
        waitForText { it == "packslip:tool.example.com" }
        assertSame(opened, instrumentation.waitForMonitorWithTimeout(monitor, 5_000))
      } finally {
        instrumentation.removeMonitor(monitor)
      }
    }
}
