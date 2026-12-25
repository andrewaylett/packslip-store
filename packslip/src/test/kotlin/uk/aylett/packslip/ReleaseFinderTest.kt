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
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException

/** The only genuine release that we have is hk 2.8.0, so GitHub is what varies. */
class ReleaseFinderTest {
  private val bundle =
    checkNotNull(javaClass.getResource("/bundles/hk-2.8.0.sigstore.json")).readText()
  private val pages =
    mutableMapOf(
      "https://example.com/hk" to bundle,
      "https://example.com/other" to "not a bundle",
    )

  private fun release(
    tag: String,
    vararg assets: Pair<String, String> = arrayOf(BUNDLE to "https://example.com/hk"),
  ): String {
    val list =
      assets.joinToString { (name, url) -> """{"name":"$name","browser_download_url":"$url"}""" }
    return """{"tag_name":"$tag","draft":false,"assets":[$list]}"""
  }

  private fun publish(
    vararg releases: String,
    latest: String? = null,
  ) {
    pages["$API/releases?per_page=100&page=1"] = releases.joinToString(",", "[", "]")
    if (latest != null) pages["$API/releases/latest"] = latest
  }

  private fun find(
    reference: String = "jdx/hk",
    isUsable: (ReleaseStatement) -> Boolean = { true },
  ) = ReleaseFinder({ url, _ -> pages[url]?.byteInputStream() }, verifier)
    .find(ProjectReference.parse(reference), isUsable = isUsable)

  private val FoundRelease.version
    get() = release.statement.version.toString()

  @Test
  fun `takes the recommended release without listing the others`() {
    pages["$API/releases/latest"] = release("v2.8.0")
    val found = find()
    assertEquals("2.8.0", found.version)
    assertNull(found.skippedRecommendation)
  }

  @Test
  fun `takes the newest release if none is recommended`() {
    publish(release("v1.0.0"), release("v2.8.0"), release("v3.0.0-rc.1"), release("nightly"))
    assertEquals("2.8.0", find().version)
  }

  @ParameterizedTest
  @ValueSource(strings = ["v3.0.0", "v3.0.0-rc.1"])
  fun `says why it passed over a recommendation`(tag: String) {
    val recommended = release(tag, "hk.tar.gz" to "https://example.com/other")
    publish(recommended, release("v2.8.0"), latest = recommended)
    val found = find()
    assertEquals("2.8.0", found.version)
    assertTrue(tag.removePrefix("v") in found.skippedRecommendation!!)
  }

  @ParameterizedTest
  @ValueSource(strings = ["2", "2.8", "2.8.0", "v2.8.0"])
  fun `finds a requested version`(version: String) {
    publish(release("v2.8.0"), release("v3.0.0"), latest = release("v3.0.0"))
    assertEquals("2.8.0", find("jdx/hk@$version").version)
  }

  @Test
  fun `fails if there is no such version`() {
    publish(release("v2.8.0"))
    assertThrows<DiscoveryException> { find("jdx/hk@2.80") }
  }

  @ParameterizedTest
  @ValueSource(strings = ["gitlab.com/group/repo", "example.com"])
  fun `fails if it does not know where to look`(project: String) {
    assertThrows<DiscoveryException> { find(project) }
  }

  @Test
  fun `fails if there is no such repository`() {
    assertThrows<DiscoveryException> { find() }
  }

  @Test
  fun `fails if there is nothing usable`() {
    publish(release("v2.8.0"), latest = release("v2.8.0"))
    assertThrows<DiscoveryException> { find { false } }
  }

  private fun findAmong(
    vararg versions: String,
    reference: String = "jdx/hk",
    isUsable: (ReleaseStatement) -> Boolean = { true },
  ) = ReleaseFinder({ url, _ -> pages[url]?.byteInputStream() }, verifier)
    .findAmong(
      versions.map { Version.parse(it)!! }.toSet(),
      ProjectReference.parse(reference),
      isUsable = isUsable,
    )?.statement
    ?.version
    ?.toString()

  @Test
  fun `finds the newest of several versions`() {
    // Anything that it should not look at is broken, so that looking would fail.
    val broken = BUNDLE to "https://example.com/other"
    publish(release("v2.9.0", broken), release("v2.8.0"), release("v2.7.0", broken))
    assertEquals("2.8.0", findAmong("2.7.0", "2.8.0", "2.8.5"))
    assertNull(findAmong("2.8.5"))
    assertNull(findAmong("2.8.0") { false })
  }

  @Test
  fun `takes a prerelease among several versions only if asked for it`() {
    publish(release("v2.8.0").replace("{\"tag", "{\"prerelease\":true,\"tag"))
    assertNull(findAmong("2.8.0"))
    assertEquals("2.8.0", findAmong("2.8.0", reference = "jdx/hk@2"))
  }

  @Test
  fun `refuses the newest of several versions if it is broken`() {
    publish(release("v2.8.1", BUNDLE to "https://example.com/other"), release("v2.8.0"))
    assertThrows<VerificationException> { findAmong("2.8.0", "2.8.1") }
  }

  @Test
  fun `goes by what a bundle says and not by what it is called`() {
    publish(
      release(
        "v2.8.0",
        "packslip.other.sigstore.json" to "https://example.com/other",
        "packslip.tool.sigstore.json" to "https://example.com/hk",
      ),
    )
    assertEquals("2.8.0", find().version)
  }

  @Test
  fun `refuses a broken bundle rather than an older release`() {
    publish(release("v2.8.1", BUNDLE to "https://example.com/other"), release("v2.8.0"))
    assertThrows<VerificationException> { find() }
  }

  @Test
  fun `refuses a release whose tag names another version`() {
    publish(release("v2.8.1"))
    assertThrows<VerificationException> { find() }
  }

  @Test
  fun `refuses a project that may have withdrawn releases`() {
    publish(release("v2.8.0"), latest = release("v2.8.0"))
    pages["https://raw.githubusercontent.com/jdx/hk/HEAD/.well-known/packslip.json"] = "{}"
    assertThrows<DiscoveryException> { find() }
  }

  @ParameterizedTest
  @ValueSource(strings = ["not JSON", "[]", "{}", """{"tag_name":1}"""])
  fun `refuses nonsense from GitHub`(json: String) {
    publish(release("v2.8.0"), latest = json)
    assertThrows<IOException> { find() }
  }

  @Test
  fun `reads every page`() {
    pages["$API/releases?per_page=100&page=1"] =
      List(100) { release("v1.0.$it") }.joinToString(",", "[", "]")
    pages["$API/releases?per_page=100&page=2"] = "[${release("v2.8.0")}]"
    assertEquals("2.8.0", find().version)
  }

  @ParameterizedTest
  @CsvSource(
    "JDX/HK, jdx/hk, github.com/jdx/hk",
    "JDX/HK/Tool, jdx/hk, github.com/jdx/hk/Tool",
    // Renamed, transferred, or not there.
    "JDX/HK, jdx/hook, github.com/JDX/HK",
    "JDX/HK, other/hk, github.com/JDX/HK",
    "JDX/HK, , github.com/JDX/HK",
    "Example.com/HK, jdx/hk, example.com/HK",
  )
  fun `corrects only the case of a name`(
    entered: String,
    fullName: String?,
    expected: String,
  ) {
    if (fullName != null) {
      pages["https://api.github.com/repos/JDX/HK"] = """{"full_name":"$fullName"}"""
    }
    val finder = ReleaseFinder({ url, _ -> pages[url]?.byteInputStream() }, verifier)
    assertEquals(expected, finder.correctCase(ProjectName.parse(entered)).value)
  }

  private companion object {
    private const val API = "https://api.github.com/repos/jdx/hk"
    private const val BUNDLE = "packslip.sigstore.json"
    private val verifier = BundleVerifier.create()
  }
}
