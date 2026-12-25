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
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

class FetcherTest {
  @ParameterizedTest
  @CsvSource(
    "/b, https://example.com/b",
    "https://EXAMPLE.com/b, https://EXAMPLE.com/b",
    "https://example.com:443/b, https://example.com:443/b",
  )
  fun `follows a host to somewhere else on itself`(
    location: String,
    expected: String,
  ) {
    assertEquals(expected, redirectOnHost("https://example.com/a", location))
  }

  @ParameterizedTest
  @ValueSource(
    strings = [
      "https://example.net/a",
      "http://example.com/a",
      "//example.net/a",
      "https://example.com:8443/a",
      "https://example.com@example.net/a",
      "https://www.example.com/a",
      "mailto:me@example.com",
      "not a URL",
    ],
  )
  fun `does not follow it anywhere else`(location: String) {
    assertThrows<DiscoveryException> { redirectOnHost("https://example.com/a", location) }
  }

  @Test
  fun `needs to know where to go`() {
    assertThrows<DiscoveryException> { redirectOnHost("https://example.com/a", null) }
  }

  @Test
  fun `asks only for what is secure`() {
    assertThrows<IOException> { HttpFetcher().open("http://example.com/", stayOnHost = false) }
  }

  @Test
  fun `reads what it was asked for`() {
    val host = FakeHost("https://example.com/a" to FakePage(200, "hullo"))
    assertEquals("hullo", host.fetch("https://example.com/a"))
    assertEquals(0, host.open)
  }

  @Test
  fun `finds nothing if there is nothing there`() {
    val host = FakeHost("https://example.com/a" to FakePage(404))
    assertNull(host.fetch("https://example.com/a"))
    assertEquals(0, host.open)
  }

  @ParameterizedTest
  @ValueSource(ints = [301, 302, 303, 307, 308])
  fun `follows redirects itself when it has to stay on a host`(status: Int) {
    val host =
      FakeHost(
        "https://example.com/a" to FakePage(status, location = "/b"),
        "https://example.com/b" to FakePage(200, "hullo"),
      )
    assertEquals("hullo", host.fetch("https://example.com/a"))
    assertEquals(listOf(false, false), host.followed)
    assertEquals(0, host.open)
  }

  @Test
  fun `never asks another host when it has to stay on one`() {
    val host =
      FakeHost(
        "https://example.com/a" to FakePage(302, location = "/b"),
        "https://example.com/b" to FakePage(302, location = "https://example.net/"),
        "https://example.net/" to FakePage(200, "hullo"),
      )
    assertThrows<DiscoveryException> { host.fetch("https://example.com/a") }
    assertEquals(listOf("https://example.com/a", "https://example.com/b"), host.asked)
    assertEquals(0, host.open)
  }

  @Test
  fun `leaves redirects to Java otherwise`() {
    val host = FakeHost("https://example.com/a" to FakePage(200, "hullo"))
    assertEquals("hullo", host.fetch("https://example.com/a", stayOnHost = false))
    assertEquals(listOf(true), host.followed)
  }

  @Test
  fun `gives up on a host that goes round in circles`() {
    val host = FakeHost("https://example.com/a" to FakePage(302, location = "/a"))
    assertThrows<DiscoveryException> { host.fetch("https://example.com/a") }
    assertEquals(10, host.asked.size)
    assertEquals(0, host.open)
  }

  @Test
  fun `says what went wrong`() {
    val broken = FakeHost("https://example.com/a" to FakePage(500))
    val failure = assertThrows<IOException> { broken.fetch("https://example.com/a") }
    assertEquals("https://example.com/a answered with 500", failure.message)
    assertEquals(0, broken.open)

    val busy = FakeHost("https://example.com/a" to FakePage(403, remaining = "0"))
    val refusal = assertThrows<IOException> { busy.fetch("https://example.com/a") }
    assertEquals(true, refusal.message?.startsWith("GitHub will not answer"))
  }
}

private class FakePage(
  val status: Int,
  val content: String = "",
  val location: String? = null,
  val remaining: String? = null,
)

/** Stands in for the network, and remembers how it was used. */
private class FakeHost(
  vararg pages: Pair<String, FakePage>,
) {
  private val pages = pages.toMap()
  val asked = mutableListOf<String>()
  val followed = mutableListOf<Boolean>()

  /** How many connections nobody has closed. */
  var open = 0

  fun fetch(
    url: String,
    stayOnHost: Boolean = true,
  ): String? =
    HttpFetcher { Connection(it, pages.getValue(it.toString())) }
      .fetch(url, stayOnHost = stayOnHost)
      ?.decodeToString()

  private inner class Connection(
    uri: URI,
    private val page: FakePage,
  ) : HttpURLConnection(uri.toURL()) {
    override fun getResponseCode(): Int {
      asked += url.toString()
      followed += instanceFollowRedirects
      open++
      return page.status
    }

    override fun getInputStream(): InputStream = page.content.byteInputStream()

    override fun getHeaderField(name: String): String? =
      when (name) {
        "Location" -> page.location
        "X-RateLimit-Remaining" -> page.remaining
        else -> null
      }

    override fun disconnect() {
      open--
    }

    override fun usingProxy(): Boolean = false

    override fun connect() = Unit
  }
}
