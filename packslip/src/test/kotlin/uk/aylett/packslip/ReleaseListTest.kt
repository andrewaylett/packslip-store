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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

class ReleaseListTest {
  /** The example in the specification, but signed without a key. */
  private val example =
    """
    {
      "_type": "https://in-toto.io/Statement/v1",
      "subject": [
        { "name": "https://example.com/2/bundle", "digest": { "sha256": "${"a".repeat(64)}" } },
        { "name": "https://example.com/1/bundle", "digest": { "sha256": "${"b".repeat(64)}" } }
      ],
      "predicateType": "https://packslip.dev/releases/v1",
      "predicate": {
        "project": "tool.example.com",
        "generated_at": "2026-09-01T12:00:00Z",
        "expires_at": "2026-10-01T12:00:00Z",
        "sequence": 42,
        "latest": "2.0.0",
        "identity": {
          "scheme": "sigstore-oidc", "key_id": "signer", "issuer": "https://example.com"
        },
        "releases": [
          { "version": "2.0.0", "tag": "v2.0.0", "published_at": "2026-09-01T12:00:00Z",
            "packslip": "https://example.com/2/bundle", "security": true },
          { "version": "1.0.0", "published_at": "2026-08-20T12:00:00Z",
            "packslip": "https://example.com/1/bundle",
            "status": "yanked", "status_reason": "CVE-2026-1234" }
        ]
      }
    }
    """.trimIndent()

  @Test
  fun `reads a list`() {
    val list = ReleaseList.parse(example)
    assertEquals("tool.example.com", list.project.value)
    assertEquals(Instant.parse("2026-10-01T12:00:00Z"), list.expiresAt)
    assertEquals(42, list.sequence)
    assertEquals(Version.parse("2.0.0"), list.recommended)
    val (new, old) = list.releases
    assertEquals(
      ListedRelease(
        Version.parse("2.0.0")!!,
        "v2.0.0",
        "https://example.com/2/bundle",
        "a".repeat(64),
      ),
      new,
    )
    assertEquals(true, old.isWithdrawn)
    assertEquals("CVE-2026-1234", old.withdrawalReason)
  }

  @Test
  fun `allows a list to be empty`() {
    val empty =
      example
        .replace(Regex("\"releases\": \\[.*]", RegexOption.DOT_MATCHES_ALL), "\"releases\": []")
        .replace("\"latest\": \"2.0.0\",", "")
    val list = ReleaseList.parse(empty)
    assertEquals(emptyList<ListedRelease>(), list.releases)
    assertNull(list.recommended)
  }

  @ParameterizedTest
  @CsvSource(
    delimiter = '|',
    value = [
      "releases/v1 | release/v1",
      "\"yanked\" | \"recalled\"",
      "\"security\": true | \"security\": \"true\"",
      "\"latest\": \"2.0.0\" | \"latest\": \"3.0.0\"",
      "\"version\": \"1.0.0\" | \"version\": \"2.0.0\"",
      "\"version\": \"1.0.0\" | \"version\": \"v1\"",
      "\"sequence\": 42 | \"sequence\": -1",
      "\"sequence\": 42 | \"sequence\": \"42\"",
      "2026-10-01T12:00:00Z | 2026-09-01T12:00:00Z",
      "2026-08-20T12:00:00Z | yesterday",
      "\"name\": \"https://example.com/1/bundle\" | \"name\": \"https://example.com/3/bundle\"",
      "tool.example.com | tool",
    ],
  )
  fun `refuses a list that makes no sense`(
    from: String,
    to: String,
  ) {
    val changed = example.replaceFirst(from, to)
    assert(changed != example)
    assertThrows<InvalidStatementException> { ReleaseList.parse(changed) }
  }

  @ParameterizedTest
  @CsvSource(
    "tool.example.com, https://tool.example.com/.well-known/packslip.json",
    "Example.com/Tools/One, https://example.com/.well-known/packslip/Tools/One.json",
  )
  fun `knows where a domain keeps its list`(
    project: String,
    url: String,
  ) {
    assertEquals(url, ProjectName.parse(project).releaseListUrl)
  }

  @ParameterizedTest
  @ValueSource(strings = ["owner/repo", "gitlab.com/group/repo"])
  fun `does not look for a list on a forge`(project: String) {
    assertNull(ProjectName.parse(project).releaseListUrl)
  }
}
