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

import java.time.Instant

/**
 * What a project's publisher says about which releases there are.
 *
 * As with a [ReleaseStatement], reading one does not show that it is genuine.
 *
 * See <https://packslip.dev/release/v1/#the-release-list>.
 */
public data class ReleaseList(
  val project: ProjectName,
  /** Until when this may be used. Later, somebody may be hiding a newer list from us. */
  val expiresAt: Instant,
  /** This goes up with each new list, so a lower number than before means that this is an old one. */
  val sequence: Long,
  /** The version to install unless the user asked for another. It may have been withdrawn. */
  val recommended: Version?,
  val releases: List<ListedRelease>,
  val identity: SignerIdentity,
  /** The SHA-256 of something that the list covers, which may not be a release if it is empty. */
  val anyDigest: String,
) {
  public companion object {
    /** @throws InvalidStatementException if [json] is not a valid release list */
    public fun parse(json: String): ReleaseList = readReleaseList(json)
  }
}

public data class ListedRelease(
  val version: Version,
  /** The tag that the release was built from, as the publisher spells it. */
  val tag: String?,
  /** Where to find the release's own signed bundle. */
  val bundleUrl: String,
  /** The SHA-256 of that bundle, in lowercase hex. */
  val bundleDigest: String,
  /** Whether the publisher has disowned it, so that it must not be installed. */
  val isWithdrawn: Boolean = false,
  val withdrawalReason: String? = null,
)
