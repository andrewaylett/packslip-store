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

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/** How we reach the network, so that tests need not. */
public fun interface Fetcher {
  /**
   * @return what is at [url], or null if there is nothing there
   * @throws IOException if we could not find out
   */
  public fun fetch(url: String): ByteArray?
}

/** Uses the only HTTP client that a JVM and Android both have. */
public class HttpFetcher : Fetcher {
  override fun fetch(url: String): ByteArray? {
    if (!url.startsWith("https://")) throw IOException("$url is not secure")
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MS
      connection.readTimeout = TIMEOUT_MS
      // GitHub refuses requests that do not say what they are from.
      connection.setRequestProperty("User-Agent", "packslip-store")
      return when (val status = connection.responseCode) {
        HttpURLConnection.HTTP_OK -> {
          connection.inputStream.use { it.readAtMost(MAX_BYTES) }
            ?: throw IOException("$url is too big")
        }

        HttpURLConnection.HTTP_NOT_FOUND -> {
          null
        }

        else -> {
          if (connection.getHeaderField("X-RateLimit-Remaining") == "0") {
            throw IOException("GitHub will not answer any more questions for now: try again later")
          }
          throw IOException("$url answered with $status")
        }
      }
    } finally {
      connection.disconnect()
    }
  }

  /** [InputStream.readNBytes] would do, but Android 12 does not have it. */
  private fun InputStream.readAtMost(limit: Int): ByteArray? {
    val content = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
      val count = read(buffer)
      if (count < 0) return content.toByteArray()
      content.write(buffer, 0, count)
      if (content.size() > limit) return null
    }
  }

  private companion object {
    private const val TIMEOUT_MS = 30_000

    // Metadata only: an APK should go straight to a file.
    private const val MAX_BYTES = 32 * 1024 * 1024
  }
}
