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

import uk.aylett.packslip.ReleaseFinder.Companion.MAX_CANDIDATES
import java.time.Instant

/** The release to install, and anything that the user should know about how it was chosen. */
public data class FoundRelease(
  val release: VerifiedRelease,
  /** Why this is not the release that the project recommends, or null if it is, or if none is. */
  val skippedRecommendation: String? = null,
)

/**
 * Finds the release that a reference asks for.
 *
 * See <https://packslip.dev/release/v1/#discovery>.
 */
public class ReleaseFinder(
  private val fetcher: Fetcher,
  private val verifier: BundleVerifier,
  private val now: () -> Instant = Instant::now,
) {
  private val gitHub = GitHubReleases(fetcher)

  /**
   * Fetches the list of releases that a project on its own domain has to have.
   *
   * Remember the list even if nothing comes of it, unless [AcceptedList.changesIn] has something to
   * say. Otherwise, somebody could later show us an older one, from before a release was withdrawn.
   *
   * @param accepted the last list of the project that was accepted, if any
   * @return null if [project] is on a forge, which knows for itself which releases there are
   * @throws DiscoveryException if there is no list, or it is too old
   * @throws VerificationException if the list is not genuine
   * @throws java.io.IOException if we could not find out
   */
  public fun findList(
    project: ProjectName,
    accepted: AcceptedList? = null,
  ): VerifiedList? {
    val url = project.releaseListUrl ?: return null
    // Another host cannot speak for this one, even if this one sends us there.
    val bundle =
      fetcher.fetch(url, stayOnHost = true)
        ?: throw DiscoveryException("$project does not publish a list of its releases")
    return verifier.verifyList(bundle.decodeToString(), project).also {
      checkFreshness(it.list, accepted, now())
    }
  }

  /**
   * Spells [project] as GitHub does, if only the case is different. A repository that has been
   * renamed keeps the name that the user gave, as it takes more than a name to trust the new one.
   *
   * @throws DiscoveryException if GitHub's answer makes no sense
   * @throws java.io.IOException if we could not find out
   */
  public fun correctCase(project: ProjectName): ProjectName {
    val fullName = project.repository?.let(gitHub::fullName) ?: return project
    val name = listOfNotNull("github.com", fullName, project.subpath).joinToString("/")
    return ProjectName.of(name)?.takeIf(project::isSameAs) ?: project
  }

  /**
   * @param accepted the last release of the project that was accepted, if any
   * @param list what [findList] found for the project
   * @param isUsable whether there is anything in a release that we could install. Releases without
   *   are passed over, unlike ones that fail verification, which are always an error.
   * @throws DiscoveryException if there is no such release
   * @throws VerificationException if the release is not genuine
   * @throws java.io.IOException if we could not find out
   */
  public fun find(
    reference: ProjectReference,
    accepted: AcceptedRelease? = null,
    list: VerifiedList? = null,
    isUsable: (ReleaseStatement) -> Boolean = { true },
  ): FoundRelease {
    val project = reference.project
    if (list != null) return ListedReleases(fetcher, verifier, list).find(reference, isUsable)
    val repository = repositoryOf(project)
    // First, so that we hear about new keys even while GitHub is refusing to answer us.
    verifier.refreshKeys()
    refuseReleaseList(project, repository)

    // Asking for the recommended release alone saves us from listing the rest, which matters as
    // GitHub answers very few anonymous requests.
    var skipped: String? = null
    if (reference.version == null) {
      val recommended = gitHub.latest(repository)?.let { candidate(it, project) }
      if (recommended != null) {
        val release =
          if (recommended.version.isPrerelease) {
            null
          } else {
            read(
              recommended,
              project,
              accepted,
            )
          }
        if (release != null && isUsable(release.statement)) return FoundRelease(release)
        skipped =
          "$project recommends ${recommended.version}, but " +
          when {
            recommended.version.isPrerelease -> "that is a prerelease"
            release == null -> "that has no manifest"
            else -> "that has nothing for this device"
          }
      }
    }

    val candidates = candidates(reference, repository)
    val found =
      candidates
        .asSequence()
        .take(MAX_CANDIDATES)
        .mapNotNull { read(it, project, accepted) }
        .firstOrNull { isUsable(it.statement) }
    if (found != null) return FoundRelease(found, skipped)
    if (candidates.isEmpty()) {
      throw DiscoveryException("$reference has no releases with a manifest")
    }
    throw nothingUsable(reference, candidates.size)
  }

  /**
   * Finds the newest of [versions], for when what [find] recommends will not do.
   *
   * @return null if none of them is still there and usable, which is normal
   * @throws DiscoveryException if the project's releases cannot be read
   * @throws VerificationException if a release that we have to look at is not genuine
   * @throws java.io.IOException if we could not find out
   */
  public fun findAmong(
    versions: Set<Version>,
    reference: ProjectReference,
    accepted: AcceptedRelease? = null,
    list: VerifiedList? = null,
    isUsable: (ReleaseStatement) -> Boolean = { true },
  ): VerifiedRelease? {
    if (list != null) {
      return ListedReleases(fetcher, verifier, list).findAmong(versions, reference, isUsable)
    }
    val project = reference.project
    val repository = repositoryOf(project)
    refuseReleaseList(project, repository)
    return candidates(reference, repository)
      .asSequence()
      .filter { it.version in versions }
      // This is how to take back a release on GitHub without deleting it.
      .filterNot { reference.version == null && it.release.isPrerelease }
      .mapNotNull { read(it, project, accepted) }
      .firstOrNull { isUsable(it.statement) }
  }

  private fun repositoryOf(project: ProjectName): GitHubRepository =
    project.repository
      ?: throw DiscoveryException("Packslip has no way to find the releases of $project")

  /** Every release that might be what [reference] asks for, newest first. */
  private fun candidates(
    reference: ProjectReference,
    repository: GitHubRepository,
  ): List<Candidate> {
    val project = reference.project
    val releases =
      gitHub.all(repository) ?: throw DiscoveryException("There is no repository for $project")
    return releases
      .filterNot { it.isDraft }
      .mapNotNull { candidate(it, project) }
      .filter {
        it.isRequested(reference.version) &&
          it.release.assets.keys
            .any(::isBundle)
      }.sortedByDescending { it.version }
  }

  /**
   * A project may publish a list that withdraws releases. We cannot read one yet, and must not
   * install what might have been withdrawn.
   */
  private fun refuseReleaseList(
    project: ProjectName,
    repository: GitHubRepository,
  ) {
    val path = project.subpath?.let { "packslip/$it.json" } ?: "packslip.json"
    val url =
      "https://raw.githubusercontent.com/${repository.owner}/${repository.name}/HEAD/.well-known/" +
        path
    if (fetcher.fetch(url) != null) {
      throw DiscoveryException("$project has a list of its releases, which we cannot read yet")
    }
  }

  private class Candidate(
    val release: GitHubRelease,
    val version: Version,
  ) {
    fun isRequested(request: String?): Boolean = isRequested(request, version, release.tag)
  }

  private fun candidate(
    release: GitHubRelease,
    project: ProjectName,
  ): Candidate? = Version.fromTag(release.tag, project)?.let { Candidate(release, it) }

  /** Fetches and verifies a release's manifest, or returns null if it has none for [project]. */
  private fun read(
    candidate: Candidate,
    project: ProjectName,
    accepted: AcceptedRelease?,
  ): VerifiedRelease? {
    val expected =
      listOfNotNull("packslip", project.subpath?.replace('/', '-'), "sigstore.json")
        .joinToString(".")
    val bundle =
      candidate.release.assets
        .filterKeys(::isBundle)
        .entries
        .sortedByDescending { it.key == expected }
        .firstNotNullOfOrNull { (name, url) ->
          val text =
            fetcher.fetch(url)?.decodeToString()
              ?: throw DiscoveryException("$url is missing from its release")
          // What counts is the project that a bundle names, not what it is called. This only looks
          // at which of the repository's tools it is for, so that a bundle from another repository
          // is refused, rather than overlooked.
          val claimed = verifier.claimedProject(text)
          val isOurs =
            if (claimed == null) name == expected else claimed.subpath == project.subpath
          text.takeIf { isOurs }
        } ?: return null
    val release = verifier.verify(bundle, project, accepted)
    val version = release.statement.version
    if (version != candidate.version) {
      throw VerificationException("The release tagged ${candidate.release.tag} is really $version")
    }
    return release
  }

  private fun isBundle(name: String) =
    name.startsWith("packslip") && name.endsWith(".sigstore.json")

  internal companion object {
    /** Enough to get past a few releases without an APK, without reading a long history of them. */
    internal const val MAX_CANDIDATES = 10
  }
}

/** See <https://packslip.dev/release/v1/#freshness-and-rollback-protection>. */
internal fun checkFreshness(
  list: ReleaseList,
  accepted: AcceptedList?,
  now: Instant,
) {
  if (list.expiresAt <= now) {
    throw DiscoveryException("${list.project}’s list of its releases expired at ${list.expiresAt}")
  }
  if (accepted != null && list.sequence < accepted.sequence) {
    throw DiscoveryException("${list.project}’s list of its releases is older than the last one")
  }
}

/** See <https://packslip.dev/release/v1/#matching-a-request>. */
internal fun isRequested(
  request: String?,
  version: Version,
  tag: String?,
): Boolean =
  when (request) {
    null -> !version.isPrerelease
    tag, tag?.removePrefix("v") -> true
    else -> version.matches(request)
  }

/** Why none of [count] releases would do, having tried the newest of them. */
internal fun nothingUsable(
  reference: ProjectReference,
  count: Int,
) = DiscoveryException(
  if (count > MAX_CANDIDATES) {
    "None of the newest $MAX_CANDIDATES releases of $reference has anything for this device"
  } else {
    "No release of $reference has anything for this device"
  },
)

public class DiscoveryException(
  message: String,
  cause: Throwable? = null,
) : Exception(message, cause)
