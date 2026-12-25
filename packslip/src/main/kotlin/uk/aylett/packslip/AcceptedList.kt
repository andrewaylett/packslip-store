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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What to remember about the last release list that was accepted, to compare the next one with.
 *
 * Its signer is separate from that of the releases, as a list has to be signed again whenever the
 * last one is about to expire, which is often the job of another workflow.
 */
@ConsistentCopyVisibility
public data class AcceptedList internal constructor(
  internal val issuer: String,
  internal val signer: String,
  internal val repositoryId: String?,
  internal val pinWorkflow: Boolean,
  internal val sequence: Long,
) {
  public constructor(list: VerifiedList) : this(
    issuer = checkNotNull(list.list.identity.issuer) { "Only keyless signers can be verified" },
    signer = list.list.identity.keyId,
    repositoryId = list.repositoryId,
    pinWorkflow = list.list.identity.pinWorkflow,
    sequence = list.list.sequence,
  )

  /** If this finds anything, nothing in [next] may be installed until the user has approved it. */
  public fun changesIn(next: VerifiedList): Set<TrustChange> =
    if (AcceptedList(next).domainSigner.changesSince(domainSigner).isEmpty()) {
      emptySet()
    } else {
      setOf(TrustChange.LIST)
    }

  internal val domainSigner
    get() = DomainSigner(issuer, signer, repositoryId, pinWorkflow)

  public fun toJson(): String =
    buildJsonObject {
      put("issuer", issuer)
      put("signer", signer)
      put("repository_id", repositoryId)
      put("pin_workflow", pinWorkflow)
      put("sequence", sequence)
    }.toString()

  public companion object {
    /** @throws IllegalArgumentException if [json] did not come from [toJson] */
    public fun fromJson(json: String): AcceptedList =
      try {
        val fields = JsonFields(Json.parseToJsonElement(json))
        AcceptedList(
          issuer = fields.string("issuer"),
          signer = fields.string("signer"),
          repositoryId = fields.optionalString("repository_id"),
          pinWorkflow = fields.boolean("pin_workflow"),
          sequence = fields.size("sequence"),
        )
      } catch (e: InvalidStatementException) {
        throw IllegalArgumentException("This is not an accepted release list", e)
      } catch (e: SerializationException) {
        throw IllegalArgumentException("This is not an accepted release list", e)
      }
  }
}
