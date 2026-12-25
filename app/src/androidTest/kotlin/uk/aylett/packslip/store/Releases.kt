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
package uk.aylett.packslip.store

import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.Artifact
import uk.aylett.packslip.ListedRelease
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseList
import uk.aylett.packslip.ReleaseStatement
import uk.aylett.packslip.SignerIdentity
import uk.aylett.packslip.VerifiedList
import uk.aylett.packslip.VerifiedRelease
import uk.aylett.packslip.Version
import java.time.Instant

val reference = ProjectReference.parse("owner/repo")

val apk = Artifact("app.apk", size = 5, format = "apk", url = "https://example.com/app.apk")

/** As if verified: only Sigstore can make a real one. */
fun release(
  version: String,
  signedAt: Instant = Instant.EPOCH,
) = VerifiedRelease(
  ReleaseStatement(
    project = reference.project,
    version = Version.parse(version)!!,
    publishedAt = Instant.EPOCH,
    tag = null,
    notesUrl = null,
    artifacts = listOf(apk),
    // Of "hello"
    digests =
      mapOf(apk.name to "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"),
    identity =
      SignerIdentity(
        SignerIdentity.Scheme.KEYLESS,
        "https://github.com/owner/repo/.github/workflows/release.yml@refs/tags/v$version",
        "https://token.actions.githubusercontent.com",
        pinWorkflow = true,
      ),
    isRepackaged = false,
  ),
  repositoryId = "1",
  signedAt = signedAt,
)

/** Also as if verified. */
fun list(
  vararg releases: ListedRelease,
  sequence: Long = 1,
  signer: String = "https://github.com/owner/repo/.github/workflows/list.yml@refs/heads/main",
) = VerifiedList(
  ReleaseList(
    project = ProjectName.parse("example.com"),
    expiresAt = Instant.MAX,
    sequence = sequence,
    recommended = null,
    releases = releases.toList(),
    identity =
      SignerIdentity(
        SignerIdentity.Scheme.KEYLESS,
        signer,
        "https://token.actions.githubusercontent.com",
        pinWorkflow = true,
      ),
    anyDigest = "0".repeat(64),
  ),
  repositoryId = "1",
)

fun installed(version: String) =
  InstalledApp("com.example", Version.parse(version)!!, AcceptedRelease(release(version)))
