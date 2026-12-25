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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

class AcceptedListTest {
  private fun list(
    signer: String = "https://github.com/owner/repo/.github/workflows/list.yml@refs/heads/main",
    issuer: String = GITHUB_ISSUER,
    repositoryId: String? = "1",
    pinWorkflow: Boolean = true,
  ) = VerifiedList(
    ReleaseList(
      project = ProjectName.parse("example.com"),
      expiresAt = Instant.MAX,
      sequence = 42,
      recommended = null,
      releases = emptyList(),
      identity = SignerIdentity(SignerIdentity.Scheme.KEYLESS, signer, issuer, pinWorkflow),
      anyDigest = "0".repeat(64),
    ),
    repositoryId,
  )

  private val last = list()
  private val otherWorkflow = "https://github.com/owner/repo/.github/workflows/other.yml@main"

  private fun assertChanges(
    from: VerifiedList,
    to: VerifiedList,
    vararg expected: TrustChange,
  ) {
    val changes = AcceptedList(to).domainSigner.changesSince(AcceptedList(from).domainSigner)
    assertEquals(expected.toSet(), changes)
    // The user has the same decision to make, whatever it was that changed.
    val summary = if (expected.isEmpty()) emptySet() else setOf(TrustChange.LIST)
    assertEquals(summary, AcceptedList(from).changesIn(to))
  }

  @Test
  fun `accepts the same workflow from another branch`() {
    assertChanges(last, list("https://github.com/Owner/Repo/.github/workflows/list.yml@v1"))
  }

  @Test
  fun `notices another signer`() {
    assertChanges(last, list(otherWorkflow), TrustChange.SIGNER)
    assertChanges(last, list(repositoryId = "2"), TrustChange.SIGNER)
    assertChanges(last, list(repositoryId = null), TrustChange.SIGNER)
    assertChanges(last, list(issuer = "https://gitlab.com"), TrustChange.SIGNER)
  }

  @Test
  fun `takes an ID from the next list if the last had none`() {
    assertChanges(list(repositoryId = null), last)
  }

  @Test
  fun `lets the workflow change only if the publisher said that it might`() {
    val unpinned = list(pinWorkflow = false)
    val moved = list(otherWorkflow, pinWorkflow = false)
    assertChanges(last, moved, TrustChange.WORKFLOW_UNPINNED)
    assertChanges(unpinned, moved)
    assertChanges(unpinned, list(otherWorkflow), TrustChange.SIGNER)
  }

  @Test
  fun `does not let another repository in when workflows may change`() {
    val unpinned = list(pinWorkflow = false)
    val other = list(repositoryId = "2", pinWorkflow = false)
    assertChanges(unpinned, other, TrustChange.SIGNER)
    assertChanges(last, other, TrustChange.WORKFLOW_UNPINNED, TrustChange.SIGNER)
    // Without IDs, only the name of the workflow says which repository it is in.
    val anonymous = list(repositoryId = null, pinWorkflow = false)
    assertChanges(anonymous, list(otherWorkflow, pinWorkflow = false), TrustChange.SIGNER)
  }

  @Test
  fun `compares the whole of a signer that is not a workflow`() {
    val person = list("me@example.com", repositoryId = null)
    assertChanges(person, person)
    assertChanges(person, list("me@example.net", repositoryId = null), TrustChange.SIGNER)
  }

  @Test
  fun `understands GitLab's workflows`() {
    val old = list("https://gitlab.com/Group/Sub/Repo//.gitlab-ci.yml@refs/heads/main")
    assertChanges(old, list("https://gitlab.com/group/sub/repo//.gitlab-ci.yml@refs/tags/v1"))
    assertChanges(
      old,
      list("https://gitlab.com/group/sub/repo//.GitLab-ci.yml@refs/tags/v1"),
      TrustChange.SIGNER,
    )
  }

  @Test
  fun `can be saved`() {
    for (list in listOf(last, list(repositoryId = null, pinWorkflow = false))) {
      val accepted = AcceptedList(list)
      assertEquals(accepted, AcceptedList.fromJson(accepted.toJson()))
    }
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "[]", "{}"])
  fun `refuses to load anything else`(json: String) {
    assertThrows<IllegalArgumentException> { AcceptedList.fromJson(json) }
  }
}
