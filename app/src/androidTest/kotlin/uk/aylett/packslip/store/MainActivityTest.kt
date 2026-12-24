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

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

  @Test
  fun opens() {
    val activity =
      instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, MainActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      )
    try {
      val deadline = SystemClock.uptimeMillis() + 20_000
      var text = textOnScreen()
      while ("Add" !in text && SystemClock.uptimeMillis() < deadline) {
        SystemClock.sleep(200)
        text = textOnScreen()
      }
      assertTrue("Only found $text", "Add" in text)
    } finally {
      instrumentation.runOnMainSync(activity::finish)
    }
  }
}
