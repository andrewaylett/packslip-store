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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory

class ArtifactSelectionConformanceTest {
  @TestFactory
  fun vectors(): List<DynamicTest> =
    conformanceCases("artifact-selection").map { case ->
      dynamicTest(case.string("name")!!) {
        val host = case.getValue("host")
        val selection =
          case.getValue("artifacts").jsonArray.map(::artifact).selectFor(
            Host(host.string("os")!!, host.string("arch")!!, host.string("libc")),
            case.getValue("formats").jsonArray.map { it.jsonPrimitive.content },
            case.string("variant"),
          )
        val expected = case.getValue("expect")
        when (selection) {
          is Selection.Selected -> {
            assertEquals(
              expected.string("artifact"),
              selection.artifact.name,
            )
          }

          is Selection.Ambiguous -> {
            assertEquals(expected.string("error"), "ambiguous")
          }

          Selection.NoMatch -> {
            assertEquals(expected.string("error"), "no-match")
          }
        }
      }
    }

  private fun artifact(json: JsonElement) =
    Artifact(
      name = json.string("name")!!,
      size =
        json.jsonObject
          .getValue("size")
          .jsonPrimitive.long,
      format = json.string("format") ?: "",
      os = json.string("os"),
      arch = json.string("arch"),
      libc = json.string("libc"),
      variant = json.string("variant"),
    )
}

internal fun conformanceCases(file: String) =
  checkNotNull(ProjectName::class.java.getResource("/conformance/$file.json"))
    .readText()
    .let(Json::parseToJsonElement)
    .jsonObject
    .getValue("cases")
    .jsonArray
    .map { it.jsonObject }

internal fun JsonElement.string(key: String): String? =
  jsonObject[key]?.jsonPrimitive?.contentOrNull
