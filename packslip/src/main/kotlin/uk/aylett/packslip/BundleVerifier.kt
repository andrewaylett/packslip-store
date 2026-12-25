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

import dev.sigstore.KeylessVerificationException
import dev.sigstore.KeylessVerifier
import dev.sigstore.VerificationOptions
import dev.sigstore.bundle.Bundle
import dev.sigstore.bundle.BundleParseException
import dev.sigstore.timestamp.client.ImmutableTimestampResponse
import dev.sigstore.trustroot.SigstoreTrustedRoot
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1UTF8String
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant

/** A release that its project really did sign. */
public data class VerifiedRelease(
  val statement: ReleaseStatement,
  /**
   * GitHub's ID for the repository. Unlike the name, it stays the same if the repository is renamed
   * and is never given to another one, so it is what to remember. Old certificates do not have it.
   */
  val repositoryId: String?,
  /**
   * When Sigstore saw the signature. Unlike [ReleaseStatement.publishedAt], the publisher cannot
   * make this any earlier than it was.
   */
  val signedAt: Instant,
)

/** A release list that really was signed by whoever it says. */
public data class VerifiedList(
  val list: ReleaseList,
  /** The forge's ID for the repository whose workflow signed the list, if that is what signed it. */
  val repositoryId: String?,
)

/** Who vouches for GitHub's workflows. */
internal const val GITHUB_ISSUER = "https://token.actions.githubusercontent.com"

/**
 * Checks who signed a bundle, and that they may sign for the project that it claims to be from.
 *
 * The name of a project on GitHub tells us who that is. A project on its own domain instead has a
 * list of its releases there, and we have to take the list's word for it.
 *
 * See <https://packslip.dev/release/v1/#rule-2-verify-the-bundle-and-downloaded-files>.
 */
public class BundleVerifier private constructor(
  private val verifier: () -> KeylessVerifier,
  private val refreshFailure: () -> Exception?,
) {
  /** Trusts Sigstore's public instance, with its latest keys. */
  public constructor(keys: SigstoreKeys) : this(keys::verifier, keys::failure)

  /** Fetches Sigstore's latest keys, if it is time to. [verify] would, but may never be reached. */
  internal fun refreshKeys() {
    verifier()
  }

  /**
   * This says nothing about any files that the release lists: compare them with the statement's
   * digests before using them.
   *
   * @param project the project that the user asked for, never one that came from the bundle
   * @param accepted the last release of [project] that was accepted, which lets us tell a renamed
   *   repository from a replacement. [AcceptedRelease.changesIn] has more to say about the result.
   * @throws VerificationException if [bundle] is not a release of [project], signed by it
   * @throws IOException if we cannot tell, as we may not have the keys that it needs
   */
  public fun verify(
    bundle: String,
    project: ProjectName,
    accepted: AcceptedRelease? = null,
  ): VerifiedRelease {
    if (project.repository == null) {
      refuse("Only a list of its releases can say who signs for $project")
    }
    val (parsed, statement) = read(bundle, ReleaseStatement::parse)
    val certificate = checkSignature(parsed, statement.digests.values.first(), statement.identity)
    val signed =
      statement.project.repository ?: refuse("The release is of ${statement.project}, not $project")
    checkRepository(certificate, signed)
    val repositoryId = certificate.text(REPOSITORY_ID)
    checkIdentity(project, statement.project, repositoryId, accepted?.repositoryId)
    return VerifiedRelease(statement, repositoryId, signedAt(parsed))
  }

  /**
   * This says that the list is genuine, and not that it is current or that its signer is to be
   * trusted: [AcceptedList] has more to say about that.
   *
   * @param bundle what is at [ProjectName.releaseListUrl], and nowhere else. Unless we have seen the
   *   project before, coming from there is the only sign that whoever signed this had any right to.
   * @throws VerificationException if [bundle] is not a release list of [project]
   */
  internal fun verifyList(
    bundle: String,
    project: ProjectName,
  ): VerifiedList {
    if (project.releaseListUrl == null) refuse("$project is not on a domain of its own")
    val (parsed, list) = read(bundle, ReleaseList::parse)
    val certificate = checkSignature(parsed, list.anyDigest, list.identity)
    if (list.project != project) refuse("The list is of ${list.project}, not of $project")
    return VerifiedList(list, certificate.text(REPOSITORY_ID))
  }

  /**
   * As [verify], but for a release of a project on its own domain.
   *
   * Any signer will do, because the list vouches for the exact bundle. It is for
   * [AcceptedRelease.changesIn] to notice if that is not who signed the last release.
   */
  internal fun verifyListed(
    bundle: ByteArray,
    listed: ListedRelease,
    list: VerifiedList,
  ): VerifiedRelease {
    require(listed in list.list.releases) { "${listed.version} is from another list" }
    val digest = MessageDigest.getInstance("SHA-256").digest(bundle).toHexString()
    if (digest != listed.bundleDigest) {
      refuse("What is at ${listed.bundleUrl} is not what the list of releases describes")
    }
    val (parsed, statement) = read(bundle.decodeToString(), ReleaseStatement::parse)
    val certificate = checkSignature(parsed, statement.digests.values.first(), statement.identity)
    if (statement.project != list.list.project) {
      refuse("The release is of ${statement.project}, not of ${list.list.project}")
    }
    if (statement.version != listed.version) {
      refuse("The release listed as ${listed.version} is really ${statement.version}")
    }
    return VerifiedRelease(statement, certificate.text(REPOSITORY_ID), signedAt(parsed))
  }

  /** Which project a bundle says it is for, or null if it does not say. This proves nothing. */
  internal fun claimedProject(bundle: String): ProjectName? =
    try {
      read(bundle, ReleaseStatement::parse).second.project
    } catch (_: VerificationException) {
      null
    }

  private fun <T> read(
    bundle: String,
    parse: (String) -> T,
  ): Pair<Bundle, T> {
    val parsed =
      try {
        Bundle.from(StringReader(bundle))
      } catch (e: BundleParseException) {
        throw VerificationException("This is not a Sigstore bundle", e)
      }
    val envelope =
      parsed.dsseEnvelope.orElse(null) ?: refuse("The bundle does not contain a statement")
    // Sigstore wants the digest of a file that the statement covers, so we have to read the
    // statement before we can trust it. Nothing else may happen to it until it is verified.
    val statement =
      try {
        parse(envelope.payload.decodeToString(throwOnInvalidSequence = true))
      } catch (e: InvalidStatementException) {
        throw VerificationException("The signed statement is not valid: ${e.message}", e)
      } catch (e: CharacterCodingException) {
        throw VerificationException("The signed statement is not text", e)
      }
    return parsed to statement
  }

  /** Only for a bundle whose signature has been verified, which checks these times too. */
  private fun signedAt(bundle: Bundle): Instant {
    val entry = bundle.entries.first()
    // Newer logs leave the time to a timestamp authority. A time that the log did not sign for
    // could have been written by anybody.
    if (entry.verification.signedEntryTimestamp != null) return entry.integratedTimeInstant
    return bundle.timestamps
      .map {
        ImmutableTimestampResponse
          .builder()
          .encoded(*it.rfc3161Timestamp)
          .build()
          .genTime
          .toInstant()
      }.min()
  }

  /** @return the certificate of whoever signed [bundle] */
  private fun checkSignature(
    bundle: Bundle,
    digest: String,
    claimed: SignerIdentity,
  ): X509Certificate {
    if (claimed.scheme == SignerIdentity.Scheme.KEY) {
      refuse("This is signed with the publisher's own key, which we cannot check yet")
    }
    try {
      verifier().verify(digest.hexToByteArray(), bundle, VerificationOptions.empty())
    } catch (e: KeylessVerificationException) {
      val refusal = "The signature is not valid: ${e.message}"
      val failure = refreshFailure() ?: throw VerificationException(refusal, e)
      // It may be good after all, if it was made with a key that we have not heard of.
      val excuse = "we could not refresh Sigstore's keys: ${failure.message ?: failure}"
      throw IOException("$refusal ($excuse)", e)
    }
    val certificate = bundle.certPath.certificates.first() as X509Certificate
    checkSigner(certificate, claimed)
    return certificate
  }

  /** The statement has to be honest about who signed it. */
  private fun checkSigner(
    certificate: X509Certificate,
    claimed: SignerIdentity,
  ) {
    val names = certificate.subjectAlternativeNames.orEmpty().map { it[1] }
    if (
      claimed.scheme != SignerIdentity.Scheme.KEYLESS ||
      names != listOf(claimed.keyId) ||
      certificate.text(ISSUER) != claimed.issuer
    ) {
      refuse("The statement says that ${claimed.keyId} signed it, but it was $names")
    }
  }

  private fun checkRepository(
    certificate: X509Certificate,
    expected: GitHubRepository,
  ) {
    val issuer = certificate.text(ISSUER)
    if (issuer != GITHUB_ISSUER) refuse("The signer was vouched for by $issuer, not by GitHub")
    val url = "https://github.com/${expected.owner}/${expected.name}"
    // The workflow that signed may be shared from another repository, so what counts is the
    // repository that ran it. Certificates from before that was recorded only have the workflow.
    val source = certificate.text(REPOSITORY_URL)
    val matches =
      if (source != null) {
        source.equals(url, ignoreCase = true)
      } else {
        certificate.subjectAlternativeNames
          .orEmpty()
          .all { (it[1] as? String).orEmpty().startsWith("$url/", ignoreCase = true) }
      }
    if (!matches) refuse("The release was signed by ${source ?: "another repository"}, not by $url")
  }

  /** The text of one of Fulcio's extensions, or null if the certificate has nothing to say. */
  private fun X509Certificate.text(oid: String): String? =
    getExtensionValue(oid)?.let {
      try {
        ASN1UTF8String.getInstance(ASN1OctetString.getInstance(it).octets).string.ifEmpty { null }
      } catch (e: IllegalArgumentException) {
        throw VerificationException("The signer's certificate is malformed", e)
      }
    }

  private fun refuse(message: String): Nothing = throw VerificationException(message)

  public companion object {
    // https://github.com/sigstore/fulcio/blob/main/docs/oid-info.md
    private const val ISSUER = "1.3.6.1.4.1.57264.1.8"
    private const val REPOSITORY_URL = "1.3.6.1.4.1.57264.1.12"
    private const val REPOSITORY_ID = "1.3.6.1.4.1.57264.1.15"

    /** Trusts Sigstore's public instance, as it was when this was built. */
    public fun create(): BundleVerifier {
      val keys = SigstoreTrustedRoot.from(SigstoreKeys.bundledKeys().byteInputStream())
      val verifier = SigstoreKeys.verifierFor(keys)
      return BundleVerifier({ verifier }, { null })
    }
  }
}

public class VerificationException(
  message: String,
  cause: Throwable? = null,
) : Exception(message, cause)
