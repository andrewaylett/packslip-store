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

import android.R.attr.isLightTheme
import android.content.res.Configuration
import android.content.res.Configuration.UI_MODE_NIGHT_NO
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Android recolours an app that says it is light, if the user has expanded the dark theme. Checking
 * the contrast does not reliably catch that, as it sometimes makes the whole screen light.
 */
class ThemeTest {
  private fun saysItIsLight(night: Int): Boolean {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val configuration = Configuration(app.resources.configuration).apply { uiMode = night }
    val themed =
      ContextThemeWrapper(
        app.createConfigurationContext(configuration),
        R.style.Theme_PackslipStore,
      )
    return TypedValue()
      .also { themed.theme.resolveAttribute(isLightTheme, it, true) }
      .data != 0
  }

  @Test
  fun tellsAndroidWhetherItIsDark() {
    assertEquals(true, saysItIsLight(UI_MODE_NIGHT_NO))
    assertEquals(false, saysItIsLight(UI_MODE_NIGHT_YES))
  }
}
