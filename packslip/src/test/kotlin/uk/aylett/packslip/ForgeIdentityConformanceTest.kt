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

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

class ForgeIdentityConformanceTest {
  @TestFactory
  fun vectors(): List<DynamicTest> =
    conformanceCases("forge-identity")
      // We refuse everything on GitLab before getting this far.
      .filter { it.string("requested")!!.startsWith("github.com/") }
      .map { case -> dynamicTest(case.string("name")!!) { check(case) } }

  private fun check(case: JsonObject) {
    val pin = case.getValue("pin")
    val release = case.getValue("release")
    val expected = case.getValue("expect")
    val signed = ProjectName.parse(release.string("project")!!)
    val id =
      release.jsonObject
        .getValue("certificate")
        .string("id")
    val identify = {
      checkIdentity(
        requested = ProjectName.parse(case.string("requested")!!),
        signed = signed,
        signedId = id,
        acceptedId = pin.string("repository_id"),
      )
    }
    if (expected.string("outcome") == "refuse") {
      assertThrows<VerificationException> { identify() }
    } else {
      assertDoesNotThrow { identify() }
    }

    val previousSigner = case.string("previous_signer") ?: return
    val continues = expected.jsonObject["signer_continues"] ?: return
    val previous =
      WorkflowSigner(
        previousSigner,
        ProjectName.parse(pin.string("project")!!),
        pin.string("repository_id"),
      )
    assertEquals(
      continues.jsonPrimitive.boolean,
      WorkflowSigner(release.string("signer")!!, signed, id).continues(previous),
    )
  }
}
