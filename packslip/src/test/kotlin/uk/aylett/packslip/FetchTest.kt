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
import java.io.IOException
import java.io.InputStream

class FetchTest {
  @Test
  fun `gives up on metadata that never ends`() {
    val endless =
      object : InputStream() {
        override fun read() = 0

        override fun read(
          buffer: ByteArray,
          offset: Int,
          length: Int,
        ) = length
      }
    val e = assertThrows<IOException> { Fetcher { _, _ -> endless }.fetch("https://example.com/") }
    assertEquals("https://example.com/ is too big", e.message)
  }
}
