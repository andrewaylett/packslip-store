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

/**
 * Somebody who signed for a project on its own domain.
 *
 * On GitHub, the name of a project says which repository has to sign for it. A domain says nothing
 * about who signs, so all that we can check is that it is still whoever it was before.
 *
 * See <https://packslip.dev/release/v1/#comparing-signers>.
 */
internal class DomainSigner(
  private val issuer: String,
  identity: String,
  private val repositoryId: String?,
  private val pinWorkflow: Boolean,
) {
  private val workflow = workflowOf(identity)

  fun changesSince(previous: DomainSigner): Set<TrustChange> =
    buildSet {
      if (previous.pinWorkflow && !pinWorkflow) add(TrustChange.WORKFLOW_UNPINNED)
      if (!continues(previous)) add(TrustChange.SIGNER)
    }

  private fun continues(previous: DomainSigner): Boolean {
    // Two forges can use the same ID for different repositories.
    if (issuer != previous.issuer) return false
    // Not every signer is a forge's workflow, so there may be no ID to compare.
    if (previous.repositoryId != null && repositoryId != previous.repositoryId) return false
    val mayMove = !pinWorkflow && previous.repositoryId != null
    // This asks the user about a renamed repository, as its workflows have new names too.
    return mayMove || workflow == previous.workflow
  }

  private companion object {
    private val GITHUB_REPOSITORY = Regex("https://github\\.com/[^/]+/[^/]+/")
    private val GITLAB_REPOSITORY = Regex("https://gitlab\\.com/.+?//")

    private fun workflowOf(identity: String): String {
      // Anything else, such as an email address, is not a workflow and has no branch or tag.
      if (!identity.startsWith("https://")) return identity
      val workflow = identity.substringBeforeLast('@')
      // Forges ignore the case of a repository's name, but not that of the files in it.
      val repository =
        GITHUB_REPOSITORY.matchAt(workflow, 0) ?: GITLAB_REPOSITORY.matchAt(workflow, 0)
      val name = repository?.value.orEmpty()
      return name.lowercase() + workflow.drop(name.length)
    }
  }
}
