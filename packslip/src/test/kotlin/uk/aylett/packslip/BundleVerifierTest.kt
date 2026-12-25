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
package uk.aylett.packslip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant
import java.util.Base64

/** Uses a real release, as there is no other way to get a signature that Sigstore vouches for. */
class BundleVerifierTest {
  private val verifier = BundleVerifier.create()
  private val bundle =
    checkNotNull(javaClass.getResource("/bundles/hk-2.8.0.sigstore.json")).readText()

  @ParameterizedTest
  @ValueSource(strings = ["jdx/hk", "JDX/HK"])
  fun `accepts a genuine release`(name: String) {
    val release = verifier.verify(bundle, ProjectName.parse(name))
    assertEquals("2.8.0", release.statement.version.toString())
    assertEquals("922514152", release.repositoryId)
    assertEquals(SIGNED_AT, release.signedAt)
  }

  @Test
  fun `needs the log to sign for its time`() {
    val unsigned = bundle.replace(Regex("\"inclusionPromise\":\\s*\\{[^}]*\\},"), "")
    val moved = unsigned.replace("\"${SIGNED_AT.epochSecond}\"", "\"1\"")
    assertNotEquals(unsigned, moved)
    val release = verifier.verify(moved, ProjectName.parse("jdx/hk"))
    assertEquals(SIGNED_AT, release.signedAt)
  }

  @ParameterizedTest
  @ValueSource(strings = ["jdx/mise", "jdx/hk/tool", "hk.example.com", "gitlab.com/jdx/hk"])
  fun `refuses a release of something else`(name: String) {
    assertThrows<VerificationException> { verifier.verify(bundle, ProjectName.parse(name)) }
  }

  @Test
  fun `follows a renamed repository but not a replacement`() {
    val accepted = AcceptedRelease(verifier.verify(bundle, ProjectName.parse("jdx/hk")))
    val oldName = ProjectName.parse("jdx/old-name")
    assertEquals("922514152", verifier.verify(bundle, oldName, accepted).repositoryId)
    assertThrows<VerificationException> {
      verifier.verify(bundle, ProjectName.parse("jdx/hk"), accepted.copy(repositoryId = "1"))
    }
  }

  @Test
  fun `refuses a changed statement`() {
    val payload = Regex("\"payload\":\\s*\"([^\"]+)\"").find(bundle)!!.groupValues[1]
    val statement = Base64.getDecoder().decode(payload).decodeToString()
    val changed = statement.replace("2.8.0", "2.8.1")
    val encoded = Base64.getEncoder().encodeToString(changed.toByteArray())
    val exception =
      assertThrows<VerificationException> {
        verifier.verify(bundle.replace(payload, encoded), ProjectName.parse("jdx/hk"))
      }
    assertTrue(exception.message!!.startsWith("The signature is not valid"), exception.message)
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "{}", "[]", "not JSON"])
  fun `refuses what is not a bundle`(text: String) {
    assertThrows<VerificationException> { verifier.verify(text, ProjectName.parse("jdx/hk")) }
  }

  private companion object {
    private val SIGNED_AT = Instant.parse("2026-10-20T19:21:06Z")
  }
}
