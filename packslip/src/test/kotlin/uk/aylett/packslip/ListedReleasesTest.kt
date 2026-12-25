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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.time.Instant

/** The only genuine release that we have from a domain is Packslip 1.12.2, so the list varies. */
class ListedReleasesTest {
  private val project = ProjectName.parse("packslip.dev")
  private val bundle =
    checkNotNull(javaClass.getResource("/bundles/packslip-1.12.2.sigstore.json")).readText()
  private val pages = mutableMapOf(url("1.12.2") to bundle)
  private val finder =
    ReleaseFinder({ url, _ -> pages[url]?.byteInputStream() }, verifier)

  private fun url(version: String) = "https://example.com/$version"

  private fun listed(
    version: String,
    isWithdrawn: Boolean = false,
  ) = ListedRelease(
    version = Version.parse(version)!!,
    tag = "release-$version",
    bundleUrl = url(version),
    bundleDigest = DIGEST,
    isWithdrawn = isWithdrawn,
    withdrawalReason = if (isWithdrawn) "it eats laundry" else null,
  )

  private fun list(
    vararg releases: ListedRelease,
    recommended: String? = null,
  ) = ReleaseList(
    project = project,
    expiresAt = Instant.EPOCH.plusSeconds(1),
    sequence = 42,
    recommended = recommended?.let(Version::parse),
    releases = releases.toList(),
    identity = SignerIdentity(SignerIdentity.Scheme.KEYLESS, "signer", "issuer", true),
    anyDigest = DIGEST,
  )

  private fun find(
    list: ReleaseList,
    version: String = "",
    isUsable: (ReleaseStatement) -> Boolean = { true },
  ) = finder.find(
    ProjectReference.parse("packslip.dev$version"),
    list = VerifiedList(list, null),
    isUsable = isUsable,
  )

  private val FoundRelease.version
    get() = release.statement.version.toString()

  @Test
  fun `takes the newest release if none is recommended`() {
    val found = find(list(listed("1.0.0"), listed("1.12.2"), listed("2.0.0-rc.1")))
    assertEquals("1.12.2", found.version)
    assertNull(found.skippedRecommendation)
  }

  @Test
  fun `takes the recommended release over a newer one`() {
    val found = find(list(listed("2.0.0"), listed("1.12.2"), recommended = "1.12.2"))
    assertEquals("1.12.2", found.version)
    assertNull(found.skippedRecommendation)
  }

  @Test
  fun `says why it passed over a recommendation`() {
    val withdrawn = listed("2.0.0", isWithdrawn = true)
    val found = find(list(withdrawn, listed("1.12.2"), recommended = "2.0.0"))
    assertEquals("1.12.2", found.version)
    assertTrue("withdrawn" in found.skippedRecommendation!!)
    val prerelease = list(listed("2.0.0-rc.1"), listed("1.12.2"), recommended = "2.0.0-rc.1")
    assertTrue("prerelease" in find(prerelease).skippedRecommendation!!)
  }

  @ParameterizedTest
  @ValueSource(strings = ["@1", "@1.12", "@1.12.2", "@release-1.12.2"])
  fun `finds a requested version`(version: String) {
    val list = list(listed("1.12.2"), listed("2.0.0"), recommended = "2.0.0")
    val found = find(list, version)
    assertEquals("1.12.2", found.version)
    assertNull(found.skippedRecommendation)
  }

  @Test
  fun `never finds a withdrawn release`() {
    val list = list(listed("1.12.2", isWithdrawn = true))
    for (version in listOf("", "@1.12.2")) {
      val exception = assertThrows<DiscoveryException> { find(list, version) }
      assertTrue("it eats laundry" in exception.message!!, exception.message)
    }
  }

  @Test
  fun `fails if there is nothing to find`() {
    assertThrows<DiscoveryException> { find(list()) }
    assertThrows<DiscoveryException> { find(list(listed("1.12.2")), "@2") }
    assertThrows<DiscoveryException> { find(list(listed("1.12.2"))) { false } }
    // It is listed, but missing.
    assertThrows<IOException> { find(list(listed("1.12.2"), listed("1.13.0"))) }
  }

  @Test
  fun `refuses a bundle that is not the one listed`() {
    pages[url("1.13.0")] = bundle
    assertThrows<VerificationException> { find(list(listed("1.12.2"), listed("1.13.0"))) }
    pages[url("1.12.2")] = "$bundle "
    assertThrows<VerificationException> { find(list(listed("1.12.2"))) }
  }

  @Test
  fun `finds the newest of several versions`() {
    // Neither of the others is really there, so looking at one fails.
    val releases = list(listed("2.0.0"), listed("1.12.2"), listed("1.0.0"))

    fun findAmong(
      vararg versions: String,
      list: ReleaseList = releases,
      isUsable: (ReleaseStatement) -> Boolean = { true },
    ) = finder
      .findAmong(
        versions.map { Version.parse(it)!! }.toSet(),
        ProjectReference.parse("packslip.dev"),
        list = VerifiedList(list, null),
        isUsable = isUsable,
      )?.statement
      ?.version
      ?.toString()

    assertEquals("1.12.2", findAmong("1.0.0", "1.12.2", "1.13.0"))
    assertNull(findAmong("1.13.0"))
    assertNull(findAmong("1.12.2") { false })
    assertNull(findAmong("1.12.2", list = list(listed("1.12.2", isWithdrawn = true))))
  }

  @Test
  fun `needs a genuine list from the project's own domain`() {
    assertThrows<DiscoveryException> { finder.findList(project) }
    val asked = mutableListOf<Pair<String, Boolean>>()
    val other =
      ReleaseFinder({ url, stayOnHost ->
        asked += url to stayOnHost
        bundle.byteInputStream()
      }, verifier)
    assertThrows<VerificationException> { other.findList(project) }
    assertEquals(listOf("https://packslip.dev/.well-known/packslip.json" to true), asked)
    assertNull(other.findList(ProjectName.parse("jdx/hk")))
  }

  @Test
  fun `refuses an old list`() {
    val list = list()
    val accepted = AcceptedList(VerifiedList(list, null))
    assertDoesNotThrow { checkFreshness(list, accepted, Instant.EPOCH) }
    assertDoesNotThrow { checkFreshness(list.copy(sequence = 43), accepted, Instant.EPOCH) }
    assertThrows<DiscoveryException> { checkFreshness(list, null, list.expiresAt) }
    assertThrows<DiscoveryException> {
      checkFreshness(list.copy(sequence = 41), accepted, Instant.EPOCH)
    }
  }

  private companion object {
    private const val DIGEST =
      "a4120ee31edb3ab8234bcb32053b6eb7546edc3925fa605cd8e81f4e74f9da3b"
    private val verifier = BundleVerifier.create()
  }
}
