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

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A way in which a release deserves less trust than the last one that was accepted. */
public enum class TrustChange {
  /** Something else signed it. */
  SIGNER,

  /** It no longer promises to be signed by the same workflow each time. */
  WORKFLOW_UNPINNED,

  /** Somebody other than the publisher now makes the statements. */
  REPACKAGED,

  /** It says less about how its files were built. */
  PROVENANCE,

  /** The list that it was found in is not signed as the last one was. */
  LIST,
}

/**
 * What to remember about the last release that was accepted, to compare the next one with.
 *
 * See <https://packslip.dev/release/v1/#rule-3-enforce-no-downgrade>.
 */
@ConsistentCopyVisibility
public data class AcceptedRelease internal constructor(
  /** As it was called when the release was signed. */
  internal val project: ProjectName,
  internal val repositoryId: String?,
  internal val issuer: String,
  internal val signer: String,
  internal val pinWorkflow: Boolean,
  internal val isRepackaged: Boolean,
  internal val provenance: Map<Build, List<Int>>,
) {
  /** Files that differ only in format are the same build. */
  internal data class Build(
    val os: String?,
    val arch: String?,
    val libc: String?,
    val variant: String?,
  )

  public constructor(release: VerifiedRelease) : this(
    project = release.statement.project,
    repositoryId = release.repositoryId,
    issuer =
      checkNotNull(release.statement.identity.issuer) { "Only keyless signers can be verified" },
    signer = release.statement.identity.keyId,
    pinWorkflow = release.statement.identity.pinWorkflow,
    isRepackaged = release.statement.isRepackaged,
    provenance =
      release.statement.artifacts
        .groupBy({ Build(it.os, it.arch, it.libc, it.variant) }, { it.provenance.size })
        .mapValues { (_, counts) -> counts.sortedDescending() },
  )

  /** If this finds anything, [next] must not be installed until the user has approved it. */
  public fun changesIn(next: VerifiedRelease): Set<TrustChange> {
    val new = AcceptedRelease(next)
    return buildSet {
      addAll(new.signerChangesSince(this@AcceptedRelease))
      if (new.isRepackaged && !isRepackaged) add(TrustChange.REPACKAGED)
      if (new.dropsProvenanceOf(this@AcceptedRelease)) add(TrustChange.PROVENANCE)
    }
  }

  private fun signerChangesSince(previous: AcceptedRelease): Set<TrustChange> =
    when {
      project.repository == null -> domainSigner.changesSince(previous.domainSigner)
      previous.pinWorkflow && !pinWorkflow -> setOf(TrustChange.WORKFLOW_UNPINNED)
      pinWorkflow && !workflow.continues(previous.workflow) -> setOf(TrustChange.SIGNER)
      else -> emptySet()
    }

  private val domainSigner
    get() = DomainSigner(issuer, signer, repositoryId, pinWorkflow)

  private val workflow
    get() = WorkflowSigner(signer, project, repositoryId)

  private fun dropsProvenanceOf(previous: AcceptedRelease): Boolean {
    val proven = previous.provenance.filterValues { it.first() > 0 }
    val kept = proven.filterKeys { it in provenance }
    return (proven.isNotEmpty() && kept.isEmpty()) ||
      kept.any { (build, counts) ->
        counts.zip(provenance.getValue(build)).any { (old, new) -> new < old }
      }
  }

  public fun toJson(): String =
    buildJsonObject {
      put("project", project.value)
      put("repository_id", repositoryId)
      put("issuer", issuer)
      put("signer", signer)
      put("pin_workflow", pinWorkflow)
      put("repackaged", isRepackaged)
      putJsonArray("provenance") {
        for ((build, counts) in provenance) {
          addJsonObject {
            put("os", build.os)
            put("arch", build.arch)
            put("libc", build.libc)
            put("variant", build.variant)
            putJsonArray("counts") { counts.forEach { add(it) } }
          }
        }
      }
    }.toString()

  public companion object {
    /** @throws IllegalArgumentException if [json] did not come from [toJson] */
    public fun fromJson(json: String): AcceptedRelease =
      try {
        val fields = JsonFields(Json.parseToJsonElement(json))
        AcceptedRelease(
          project = ProjectName.parse(fields.string("project")),
          repositoryId = fields.optionalString("repository_id"),
          // We used to accept only what GitHub vouched for, so did not say so.
          issuer = fields.optionalString("issuer") ?: GITHUB_ISSUER,
          signer = fields.string("signer"),
          pinWorkflow = fields.boolean("pin_workflow"),
          isRepackaged = fields.boolean("repackaged"),
          provenance = fields.requiredList("provenance", ::readBuild).toMap(),
        )
      } catch (e: InvalidStatementException) {
        throw IllegalArgumentException("This is not an accepted release", e)
      } catch (e: SerializationException) {
        throw IllegalArgumentException("This is not an accepted release", e)
      }

    private fun readBuild(
      json: JsonElement,
      path: String,
    ): Pair<Build, List<Int>> {
      val fields = JsonFields(json, path)
      val build =
        Build(
          os = fields.optionalString("os"),
          arch = fields.optionalString("arch"),
          libc = fields.optionalString("libc"),
          variant = fields.optionalString("variant"),
        )
      val counts =
        fields.requiredList("counts") { count, at ->
          (count as? JsonPrimitive)?.content?.toIntOrNull() ?: invalid("$at must be a number")
        }
      checkThat(counts.isNotEmpty()) { "$path has no counts" }
      return build to counts
    }
  }
}
