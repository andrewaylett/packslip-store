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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

class AcceptedReleaseTest {
  private val apk = artifact("a.apk", provenance = 2)
  private val last = release(apk)

  private fun artifact(
    name: String,
    arch: String = "aarch64",
    provenance: Int = 0,
  ) = Artifact(
    name = name,
    size = 1,
    format = name.substringAfterLast('.'),
    os = "android",
    arch = arch,
    provenance = List(provenance) { "https://example.com/$it" }.toSet(),
  )

  private fun release(
    vararg artifacts: Artifact,
    workflow: String = "release.yml@refs/tags/v1",
    pinWorkflow: Boolean = true,
    isRepackaged: Boolean = false,
    repositoryId: String? = "1",
    project: String = "owner/repo",
    owner: String = "owner",
  ) = VerifiedRelease(
    ReleaseStatement(
      project = ProjectName.parse(project),
      version = Version.parse("1.0.0")!!,
      publishedAt = Instant.EPOCH,
      tag = null,
      notesUrl = null,
      artifacts = artifacts.toList(),
      digests = emptyMap(),
      identity =
        SignerIdentity(
          SignerIdentity.Scheme.KEYLESS,
          "https://github.com/$owner/repo/.github/workflows/$workflow",
          "https://token.actions.githubusercontent.com",
          pinWorkflow,
        ),
      isRepackaged = isRepackaged,
    ),
    repositoryId,
    signedAt = Instant.EPOCH,
  )

  private fun changes(
    from: VerifiedRelease,
    to: VerifiedRelease,
  ) = AcceptedRelease(from).changesIn(to)

  @Test
  fun `accepts the same workflow at a new tag`() {
    val next = release(apk, workflow = "release.yml@refs/tags/v2")
    assertEquals(emptySet<TrustChange>(), changes(last, next))
  }

  @Test
  fun `notices another workflow`() {
    val next = release(apk, workflow = "other.yml@refs/tags/v1")
    assertEquals(setOf(TrustChange.SIGNER), changes(last, next))
  }

  @Test
  fun `notices once when the workflow is no longer pinned`() {
    val unpinned = release(apk, workflow = "other.yml@refs/tags/v1", pinWorkflow = false)
    assertEquals(setOf(TrustChange.WORKFLOW_UNPINNED), changes(last, unpinned))
    assertEquals(
      emptySet<TrustChange>(),
      changes(unpinned, release(apk, pinWorkflow = false)),
    )
    assertEquals(setOf(TrustChange.SIGNER), changes(unpinned, last))
  }

  @Test
  fun `notices a repackager`() {
    val repackaged = release(apk, isRepackaged = true)
    assertEquals(setOf(TrustChange.REPACKAGED), changes(last, repackaged))
    assertEquals(emptySet<TrustChange>(), changes(repackaged, last))
  }

  @Test
  fun `notices when a build has less provenance`() {
    val less = release(artifact("a.apk", provenance = 1))
    assertEquals(setOf(TrustChange.PROVENANCE), changes(last, less))
    assertEquals(emptySet<TrustChange>(), changes(less, last))
  }

  @Test
  fun `notices when every build with provenance is gone`() {
    val other = release(artifact("a.apk", arch = "x86_64", provenance = 2))
    assertEquals(setOf(TrustChange.PROVENANCE), changes(last, other))
  }

  @Test
  fun `compares the formats of a build together`() {
    val both = release(apk, artifact("a.zip", provenance = 2))
    assertEquals(emptySet<TrustChange>(), changes(both, last))
    val weaker = release(apk, artifact("a.zip", provenance = 1))
    assertEquals(setOf(TrustChange.PROVENANCE), changes(both, weaker))
  }

  @Test
  fun `goes only by who signed before if the project is on its own domain`() {
    val signed = release(apk, project = "example.com")
    val renamed = release(apk, project = "example.com", owner = "other")
    val recreated = release(apk, project = "example.com", repositoryId = "2")
    assertEquals(emptySet<TrustChange>(), changes(signed, signed))
    assertEquals(setOf(TrustChange.SIGNER), changes(signed, renamed))
    assertEquals(setOf(TrustChange.SIGNER), changes(signed, recreated))
  }

  @Test
  fun `can load what was saved when only GitHub was supported`() {
    val json = AcceptedRelease(last).toJson()
    val issuer = "\"issuer\":\"https://token.actions.githubusercontent.com\","
    assertTrue(issuer in json)
    assertEquals(AcceptedRelease(last), AcceptedRelease.fromJson(json.replace(issuer, "")))
  }

  @Test
  fun `can be saved`() {
    val onDomain = release(apk, project = "example.com")
    for (release in listOf(last, release(apk, repositoryId = null), release(), onDomain)) {
      val accepted = AcceptedRelease(release)
      assertEquals(accepted, AcceptedRelease.fromJson(accepted.toJson()))
    }
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "[]", "{}", """{"project":"nonsense"}"""])
  fun `refuses to load anything else`(json: String) {
    assertThrows<IllegalArgumentException> { AcceptedRelease.fromJson(json) }
  }
}
