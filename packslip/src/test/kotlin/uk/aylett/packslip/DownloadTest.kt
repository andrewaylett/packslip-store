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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant

class DownloadTest {
  private val apk = Artifact("a.apk", size = 5, format = "apk", url = "https://example.com/a.apk")

  private fun download(
    content: String?,
    artifact: Artifact = apk,
  ): String {
    val statement =
      ReleaseStatement(
        project = ProjectName.parse("owner/repo"),
        version = Version.parse("1.0.0")!!,
        publishedAt = Instant.EPOCH,
        tag = null,
        notesUrl = null,
        artifacts = listOf(artifact),
        // Of "hello"
        digests =
          mapOf(
            "a.apk" to "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
          ),
        identity = SignerIdentity(SignerIdentity.Scheme.KEYLESS, "", null, true),
        isRepackaged = false,
      )
    val output = ByteArrayOutputStream()
    VerifiedRelease(statement, null, Instant.EPOCH)
      .download(artifact, { _, _ -> content?.byteInputStream() }, output)
    return output.toString()
  }

  @Test
  fun `accepts the file that the release describes`() {
    assertEquals("hello", download("hello"))
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "hell", "hullo", "hello!"])
  fun `refuses any other file`(content: String) {
    assertThrows<VerificationException> { download(content) }
  }

  @Test
  fun `fails if there is no file`() {
    assertThrows<IOException> { download(null) }
    assertThrows<IOException> { download("hello", apk.copy(url = null)) }
  }
}
