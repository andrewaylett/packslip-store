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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class VersionTest {
  @TestFactory
  fun `tag conformance vectors`(): List<DynamicTest> =
    conformanceCases("tag-versions").map { case ->
      dynamicTest(case.string("name")!!) {
        val project = ProjectName.parse(case.string("project")!!)
        assertEquals(
          case.string("expect"),
          Version.fromTag(case.string("tag")!!, project)?.toString(),
        )
      }
    }

  /** The example from the semver specification, with some numbers around it. */
  @Test
  fun `versions are in order of precedence`() {
    val ordered =
      listOf(
        "0.9.10",
        "1.0.0-alpha",
        "1.0.0-alpha.1",
        "1.0.0-alpha.beta",
        "1.0.0-beta",
        "1.0.0-beta.2",
        "1.0.0-beta.11",
        "1.0.0-rc.1",
        "1.0.0-rc.99999999999999999999",
        "1.0.0",
        "1.0.9",
        "1.0.10",
        "1.10.0",
        "2026.9.1",
      )
    assertEquals(ordered, ordered.shuffled().sortedBy(::version))
  }

  @Test
  fun `build metadata does not affect the order`() {
    assertEquals(0, version("1.2.3+one").compareTo(version("1.2.3+two")))
    assertNotEquals(version("1.2.3+one"), version("1.2.3+two"))
  }

  @Test
  fun `build metadata does not make a prerelease`() {
    assertEquals(false, version("1.2.3+rc-1").isPrerelease)
    assertEquals(true, version("1.2.3-rc.1+build").isPrerelease)
  }

  @ParameterizedTest
  @ValueSource(
    strings = [
      "",
      "1",
      "1.2",
      "v1.2.3",
      "1.2.3.4",
      "01.2.3",
      "1.2.3-",
      "1.2.3-01",
      "1.2.3+",
      " 1.2.3",
    ],
  )
  fun `refuses what is not semver`(text: String) {
    assertNull(Version.parse(text))
  }

  @ParameterizedTest
  @CsvSource(
    "20, 20.1.2, true",
    "3.1, 3.12.0, false",
    "1.2.3, 1.2.3+build.5, true",
    "1.2.3+build.5, 1.2.3+build.5, true",
    "1.2.3+build.6, 1.2.3+build.5, false",
    "1.2.0-beta, 1.2.0-beta.2, true",
    "1.2.0, 1.2.0-beta.2, false",
    "1, 1.2.0-beta.2, false",
  )
  fun `matches a request`(
    request: String,
    version: String,
    expected: Boolean,
  ) {
    assertEquals(expected, version(version).matches(request))
  }

  private fun version(text: String) = checkNotNull(Version.parse(text)) { text }
}
