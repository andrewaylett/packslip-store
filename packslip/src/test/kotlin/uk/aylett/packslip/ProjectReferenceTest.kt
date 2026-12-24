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
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class ProjectReferenceTest {
  @ParameterizedTest
  @CsvSource(
    "packslip:github.com/jdx/hk, github.com/jdx/hk,",
    "packslip:jdx/hk, github.com/jdx/hk,",
    "packslip:jdx/hk/, github.com/jdx/hk,",
    "jdx/hk, github.com/jdx/hk,",
    "' packslip:jdx/hk ', github.com/jdx/hk,",
    "packslip:github.com/owner/repo/tools/mytool, github.com/owner/repo/tools/mytool,",
    "packslip:tool.example.com, tool.example.com,",
    "packslip:example.com/tools/mytool, example.com/tools/mytool,",
    "packslip:jdx/hk@latest, github.com/jdx/hk,",
    "packslip:jdx/hk@2.5.0, github.com/jdx/hk, 2.5.0",
    "packslip:jdx/hk@v2, github.com/jdx/hk, v2",
  )
  fun `accepts what mise accepts`(
    text: String,
    project: String,
    version: String?,
  ) {
    val reference = ProjectReference.parse(text)
    assertEquals(project, reference.project.value)
    assertEquals(version, reference.version)
    assertEquals(reference, ProjectReference.parse(reference.toString()))
  }

  @ParameterizedTest
  @CsvSource(
    "GitHub.com/jdx/hk, github.com/jdx/hk",
    "packslip:GITHUB.COM/Jdx/HK@v2, github.com/Jdx/HK",
    "Tool.Example.com/Tools, tool.example.com/Tools",
  )
  fun `ignores the case of a host, but of nothing else`(
    text: String,
    project: String,
  ) {
    assertEquals(project, ProjectReference.parse(text).project.value)
  }

  @ParameterizedTest
  @ValueSource(
    strings = [
      "",
      "packslip:",
      "packslip:hk",
      "packslip:github.com/jdx",
      "packslip:https://github.com/jdx/hk",
      "packslip:tool..example.com",
      "packslip:-tool.example.com",
      "packslip:jdx/../hk",
      "packslip:jdx//hk",
      "packslip:jdx/hk@",
      "packslip:jdx/hk[variant=fips]",
      "aqua:jdx/hk",
    ],
  )
  fun `refuses anything else`(text: String) {
    assertThrows<InvalidReferenceException> { ProjectReference.parse(text) }
  }
}
