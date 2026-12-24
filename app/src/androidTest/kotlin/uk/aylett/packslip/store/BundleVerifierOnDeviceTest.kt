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

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import uk.aylett.packslip.BundleVerifier
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.VerificationException

/**
 * `:packslip` tests the rules. This is here because Android's cryptography is not the JVM's, and
 * Sigstore's library is not written with Android in mind.
 */
@RunWith(AndroidJUnit4::class)
class BundleVerifierOnDeviceTest {
  private val bundle =
    checkNotNull(javaClass.getResource("/bundles/hk-2.8.0.sigstore.json")).readText()

  @Test
  fun acceptsAGenuineRelease() {
    val release = BundleVerifier.create().verify(bundle, ProjectName.parse("jdx/hk"))
    assertEquals("2.8.0", release.statement.version.toString())
  }

  @Test
  fun refusesAReleaseOfSomethingElse() {
    assertThrows(VerificationException::class.java) {
      BundleVerifier.create().verify(bundle, ProjectName.parse("jdx/mise"))
    }
  }
}
