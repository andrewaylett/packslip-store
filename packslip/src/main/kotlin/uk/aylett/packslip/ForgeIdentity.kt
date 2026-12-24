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
 * Checks that a release signed for one repository is the project that the user asked for.
 *
 * Whoever takes over a repository's name does not get its ID, so the ID decides if we have one.
 *
 * See <https://packslip.dev/release/v1/#repository-identity-and-renames>.
 *
 * @param signed the project that the release was signed as. The certificate must agree about it.
 * @param signedId the repository's ID, from the certificate
 * @param acceptedId the ID in the last release of [requested] that we accepted
 * @throws VerificationException if they are different projects
 */
internal fun checkIdentity(
  requested: ProjectName,
  signed: ProjectName,
  signedId: String?,
  acceptedId: String?,
) {
  if (signedId != null && acceptedId != null) {
    if (signedId != acceptedId) {
      throw VerificationException(
        "$signed is not the repository that $requested used to be, even if it has the same name",
      )
    }
    // It may have been renamed, but one of its tools never becomes another.
    if (signed.subpath == requested.subpath) return
  } else if (signed.isSameAs(requested)) {
    return
  }
  throw VerificationException("The release is of $signed, not of $requested")
}

/** Who signed a release: a workflow, and the repository that ran it. */
internal class WorkflowSigner(
  identity: String,
  project: ProjectName,
  private val repositoryId: String?,
) {
  private val runner = project.repository
  private val owner: GitHubRepository?
  private val path: String

  init {
    val segments = identity.removePrefix("https://github.com/").split('/', limit = 3)
    owner = if (segments.size == 3) GitHubRepository(segments[0], segments[1]) else null
    // What follows the @ is the branch or tag, which changes with every release.
    path = segments.last().substringBefore('@')
  }

  /** Whether the workflow is the repository's own, and not one shared from another repository. */
  private val isOwn = owner.isSameAs(runner)

  fun continues(previous: WorkflowSigner): Boolean =
    path == previous.path &&
      isOwn == previous.isOwn &&
      if (isOwn && repositoryId != null && previous.repositoryId != null) {
        repositoryId == previous.repositoryId
      } else {
        owner.isSameAs(previous.owner)
      }

  private fun GitHubRepository?.isSameAs(other: GitHubRepository?) =
    this != null &&
      other != null &&
      owner.equals(other.owner, ignoreCase = true) &&
      name.equals(other.name, ignoreCase = true)
}
