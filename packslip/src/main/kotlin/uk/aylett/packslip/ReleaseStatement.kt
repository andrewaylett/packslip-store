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
 * What a publisher says about one release.
 *
 * Reading one checks that it makes sense, and **not** that it is genuine: that depends on the
 * signature of the bundle that it came from.
 *
 * See <https://packslip.dev/release/v1/#the-release-statement>.
 */
public data class ReleaseStatement(
  val project: ProjectName,
  val version: Version,
  val publishedAt: Instant,
  /** The tag that the release was built from, as the publisher spells it. */
  val tag: String?,
  val notesUrl: String?,
  val artifacts: List<Artifact>,
  /** The SHA-256 of each file in the release, in lowercase hex, by the file's name. */
  val digests: Map<String, String>,
  val identity: SignerIdentity,
  /** Whether somebody other than the publisher made this statement. */
  val isRepackaged: Boolean,
) {
  public companion object {
    /** @throws InvalidStatementException if [json] is not a valid release statement */
    public fun parse(json: String): ReleaseStatement = readStatement(json)
  }
}

/** Who a statement says signed it, which has to be compared with who really did. */
public data class SignerIdentity(
  val scheme: Scheme,
  /** The identity in the signer's certificate, or the ID of the key. */
  val keyId: String,
  /** Who vouched for the identity. Only a [Scheme.KEYLESS] signer has one. */
  val issuer: String?,
  /** Whether a change of workflow within the same repository counts as a change of signer. */
  val pinWorkflow: Boolean,
) {
  public enum class Scheme(
    internal val value: String,
  ) {
    KEYLESS("sigstore-oidc"),
    KEY("sigstore-key"),
  }
}

public class InvalidStatementException(
  message: String,
  cause: Throwable? = null,
) : Exception(message, cause)
