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
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

class ReleaseStatementTest {
  @TestFactory
  fun `conformance vectors`(): List<DynamicTest> =
    conformanceCases("statement-validity").map { case ->
      dynamicTest(case.string("name")!!) {
        val statement = case.getValue("statement").toString()
        if (case.string("expect") == "accept") {
          ReleaseStatement.parse(statement)
        } else {
          assertThrows<InvalidStatementException> { ReleaseStatement.parse(statement) }
        }
      }
    }

  @Test
  fun `reads a release for Android`() {
    val statement = ReleaseStatement.parse(androidRelease())

    assertEquals("github.com/example/app", statement.project.value)
    assertEquals("1.2.3", statement.version.toString())
    assertEquals(Instant.parse("2026-12-23T12:00:00Z"), statement.publishedAt)
    assertEquals("v1.2.3", statement.tag)
    assertEquals(
      SignerIdentity(SignerIdentity.Scheme.KEY, "A57CC0854FE48FBF", null, pinWorkflow = true),
      statement.identity,
    )
    val apk = Artifact("app.apk", 5, "apk", os = "android", url = "https://example.com/app.apk")
    assertEquals(listOf(apk), statement.artifacts)
    assertEquals(mapOf("app.apk" to "a".repeat(64)), statement.digests)
  }

  @ParameterizedTest
  @CsvSource(
    "2026-12-23T14:00:00+02:00, 2026-12-23T12:00:00Z",
    "2026-12-23 12:00:00z, 2026-12-23T12:00:00Z",
    "2026-12-23T12:00:00.123456789Z, 2026-12-23T12:00:00.123456789Z",
    "2016-12-31T23:59:60Z, 2016-12-31T23:59:59Z",
  )
  fun `reads any RFC 3339 time`(
    text: String,
    expected: Instant,
  ) {
    assertEquals(expected, ReleaseStatement.parse(androidRelease(time = text)).publishedAt)
  }

  @ParameterizedTest
  @ValueSource(strings = ["\"5\"", "5.5", "-1", "null", "true"])
  fun `refuses a size that is not one`(size: String) {
    assertThrows<InvalidStatementException> {
      ReleaseStatement.parse(androidRelease(size = size))
    }
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "{", "[]", "null", "{}"])
  fun `refuses what is not a statement`(text: String) {
    assertThrows<InvalidStatementException> { ReleaseStatement.parse(text) }
  }

  private fun androidRelease(
    time: String = "2026-12-23T12:00:00Z",
    size: String = "5",
  ) = """
    {
      "_type": "https://in-toto.io/Statement/v1",
      "subject": [{ "name": "app.apk", "digest": { "sha256": "${"a".repeat(64)}" } }],
      "predicateType": "https://packslip.dev/release/v1",
      "predicate": {
        "project": "github.com/example/app",
        "version": "1.2.3",
        "published_at": "$time",
        "source": { "repo": "https://github.com/example/app", "tag": "v1.2.3" },
        "artifacts": [
          {
            "name": "app.apk",
            "os": "android",
            "size": $size,
            "format": "apk",
            "url": "https://example.com/app.apk"
          }
        ],
        "identity": { "scheme": "sigstore-key", "key_id": "A57CC0854FE48FBF" }
      }
    }
    """.trimIndent()
}
