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
import java.io.IOException

/** Finds releases that a project's own list describes. */
internal class ListedReleases(
  private val fetcher: Fetcher,
  private val verifier: BundleVerifier,
  private val found: VerifiedList,
) {
  private val list = found.list

  fun find(
    reference: ProjectReference,
    isUsable: (ReleaseStatement) -> Boolean,
  ): FoundRelease {
    require(reference.project == list.project) { "The list is of ${list.project}" }
    val (withdrawn, candidates) =
      list.releases
        .filter { isRequested(reference.version, it.version, it.tag) }
        .partition { it.isWithdrawn }
    if (candidates.isEmpty()) throw nothingLeft(reference, withdrawn)

    val recommended = list.releases.find { it.version == list.recommended }
    val isRecommended = { release: ListedRelease ->
      reference.version == null && release == recommended
    }
    var skipped = if (reference.version == null) recommended?.let(::reasonToSkip) else null
    for (candidate in candidates
      .sortedByDescending { it.version }
      .sortedByDescending(isRecommended)
      .take(MAX_CANDIDATES)) {
      val release = read(candidate)
      if (isUsable(release.statement)) return FoundRelease(release, skipped)
      if (isRecommended(candidate)) skipped = skip(candidate, "that has nothing for this device")
    }
    throw nothingUsable(reference, candidates.size)
  }

  /** As [ReleaseFinder.findAmong]. */
  fun findAmong(
    versions: Set<Version>,
    reference: ProjectReference,
    isUsable: (ReleaseStatement) -> Boolean,
  ): VerifiedRelease? =
    list.releases
      .filter { it.version in versions && !it.isWithdrawn }
      .filter { isRequested(reference.version, it.version, it.tag) }
      .sortedByDescending { it.version }
      .asSequence()
      .map(::read)
      .firstOrNull { isUsable(it.statement) }

  private fun reasonToSkip(recommended: ListedRelease): String? =
    when {
      recommended.isWithdrawn -> skip(recommended, "has withdrawn it")
      recommended.version.isPrerelease -> skip(recommended, "that is a prerelease")
      else -> null
    }

  private fun skip(
    recommended: ListedRelease,
    reason: String,
  ) = "${list.project} recommends ${recommended.version}, but $reason"

  private fun nothingLeft(
    reference: ProjectReference,
    withdrawn: List<ListedRelease>,
  ): DiscoveryException {
    val newest = withdrawn.maxByOrNull { it.version }
    if (newest == null) return DiscoveryException("$reference has no releases")
    val reason = newest.withdrawalReason?.let { ": $it" }.orEmpty()
    return DiscoveryException("${list.project} has withdrawn ${newest.version}$reason")
  }

  private fun read(listed: ListedRelease): VerifiedRelease {
    val bundle =
      fetcher.fetch(listed.bundleUrl)
        ?: throw IOException("${listed.bundleUrl} is listed, but is not there")
    return verifier.verifyListed(bundle, listed, found)
  }
}
