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
import org.junit.jupiter.api.Assertions.assertNotNull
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
  private val bundle = read("hk-2.8.0")

  /** From a project on its own domain. */
  private val packslip = read("packslip-1.12.2")

  private fun read(name: String) =
    checkNotNull(javaClass.getResource("/bundles/$name.sigstore.json")).readText()

  private fun verifyListed(
    project: String = "packslip.dev",
    version: String = "1.12.2",
    digest: String = PACKSLIP_DIGEST,
  ): VerifiedRelease {
    val listed =
      ListedRelease(
        Version.parse(version)!!,
        tag = null,
        bundleUrl = "https://example.com/bundle",
        bundleDigest = digest,
      )
    val list =
      ReleaseList(
        project = ProjectName.parse(project),
        expiresAt = Instant.MAX,
        sequence = 1,
        recommended = null,
        releases = listOf(listed),
        identity = SignerIdentity(SignerIdentity.Scheme.KEYLESS, "signer", "issuer", true),
        anyDigest = digest,
      )
    return verifier.verifyListed(packslip.toByteArray(), listed, VerifiedList(list, null))
  }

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
  fun `accepts a genuine release that was listed`() {
    val release = verifyListed()
    assertEquals("1.12.2", release.statement.version.toString())
    assertNotNull(release.repositoryId)
  }

  @Test
  fun `refuses a release that is not the one listed`() {
    assertThrows<VerificationException> { verifyListed(project = "example.com") }
    assertThrows<VerificationException> { verifyListed(version = "1.12.3") }
    assertThrows<VerificationException> { verifyListed(digest = "0".repeat(64)) }
  }

  @Test
  fun `does not take a release for a list`() {
    val project = ProjectName.parse("packslip.dev")
    assertThrows<VerificationException> { verifier.verifyList(packslip, project) }
  }

  @ParameterizedTest
  @ValueSource(strings = ["jdx/hk", "gitlab.com/jdx/hk"])
  fun `refuses a list for a project on a forge`(name: String) {
    assertThrows<VerificationException> { verifier.verifyList(packslip, ProjectName.parse(name)) }
  }

  @Test
  fun `says that it cannot check a key`() {
    val payload = payloadOf(packslip)
    val changed = payload.decodeToString().replace("sigstore-oidc", "sigstore-key").toByteArray()
    val keyed = packslip.replace(encode(payload), encode(changed))
    val exception =
      assertThrows<VerificationException> {
        verifier.verify(keyed, ProjectName.parse("jdx/hk"))
      }
    assertTrue("own key" in exception.message!!, exception.message)
  }

  @Test
  fun `refuses a bundle without a certificate`() {
    val certificate = Regex("\"certificate\":\\s*\\{[^}]*}")
    val keyed = certificate.replace(bundle, "\"publicKey\":{\"hint\":\"key\"}")
    assertNotEquals(bundle, keyed)
    assertThrows<VerificationException> { verifier.verify(keyed, ProjectName.parse("jdx/hk")) }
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
    val payload = payloadOf(bundle)
    val changed = payload.decodeToString().replace("2.8.0", "2.8.1").toByteArray()
    val exception =
      assertThrows<VerificationException> {
        verifier.verify(
          bundle.replace(encode(payload), encode(changed)),
          ProjectName.parse("jdx/hk"),
        )
      }
    assertTrue(exception.message!!.startsWith("The signature is not valid"), exception.message)
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "{}", "[]", "not JSON"])
  fun `refuses what is not a bundle`(text: String) {
    assertThrows<VerificationException> { verifier.verify(text, ProjectName.parse("jdx/hk")) }
  }

  private fun payloadOf(bundle: String): ByteArray {
    val payload = Regex("\"payload\":\\s*\"([^\"]+)\"").find(bundle)!!.groupValues[1]
    return Base64.getDecoder().decode(payload)
  }

  private fun encode(payload: ByteArray) = Base64.getEncoder().encodeToString(payload)

  private companion object {
    private const val PACKSLIP_DIGEST =
      "a4120ee31edb3ab8234bcb32053b6eb7546edc3925fa605cd8e81f4e74f9da3b"
    private val SIGNED_AT = Instant.parse("2026-10-20T19:21:06Z")
  }
}
