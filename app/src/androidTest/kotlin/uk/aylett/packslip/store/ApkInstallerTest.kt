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

import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import uk.aylett.packslip.VerificationException

@RunWith(AndroidJUnit4::class)
class ApkInstallerTest {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

  private fun sessions() =
    context.packageManager.packageInstaller.mySessions
      .map { it.sessionId }

  @Test
  fun abandonsADownloadThatIsNotWhatWasSigned() {
    val installer = ApkInstaller(context) { _, _ -> "hullo".byteInputStream() }
    assertThrows(VerificationException::class.java) {
      installer.install(InstallRequest(reference.project, release("1.0.0"), apk, null))
    }
    // Android takes a moment to forget a session, even once it has agreed to abandon it.
    val deadline = SystemClock.uptimeMillis() + 10_000
    while (sessions().isNotEmpty() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
    assertEquals(emptyList<Int>(), sessions())
  }
}
