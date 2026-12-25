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

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/** How we reach the network, so that tests need not. */
public fun interface Fetcher {
  /**
   * @param stayOnHost whether to fail if [url] sends us to another host
   * @return what is at [url], for the caller to close, or null if there is nothing there
   * @throws DiscoveryException if [url] has moved to somewhere that we will not follow
   * @throws IOException if we could not find out
   */
  public fun open(
    url: String,
    stayOnHost: Boolean,
  ): InputStream?
}

// Only for metadata, which is never anything like this big.
private const val MAX_BYTES = 32 * 1024 * 1024

internal fun Fetcher.fetch(
  url: String,
  stayOnHost: Boolean = false,
): ByteArray? =
  open(url, stayOnHost)?.use { it.readNBytes(MAX_BYTES + 1) }?.also {
    if (it.size > MAX_BYTES) throw IOException("$url is too big")
  }

internal inline fun InputStream.forEachChunk(action: (ByteArray, Int) -> Unit) {
  val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
  while (true) {
    val count = read(buffer)
    if (count < 0) return
    action(buffer, count)
  }
}

/**
 * Where to look instead, if [url] says that it has moved to [location].
 *
 * @throws DiscoveryException if that is on another host, as somebody has to put it right
 */
internal fun redirectOnHost(
  url: String,
  location: String?,
): String {
  val from = URI(url)
  val to =
    try {
      from.resolve(
        location ?: throw DiscoveryException("$url has moved, but does not say where to"),
      )
    } catch (e: IllegalArgumentException) {
      throw DiscoveryException("$url has moved to $location, which makes no sense", e)
    }
  val isOnHost =
    to.scheme == "https" && to.host.equals(from.host, ignoreCase = true) && to.port in HTTPS_PORTS
  if (!isOnHost) {
    throw DiscoveryException(
      "$url has moved to $to, which might not be the same project's",
    )
  }
  return to.toString()
}

/** A URL that names no port has a port of -1. */
private val HTTPS_PORTS = setOf(-1, 443)

/** Uses the only HTTP client that a JVM and Android both have. */
public class HttpFetcher internal constructor(
  private val connect: (URI) -> HttpURLConnection,
) : Fetcher {
  public constructor() : this({ it.toURL().openConnection() as HttpURLConnection })

  override fun open(
    url: String,
    stayOnHost: Boolean,
  ): InputStream? {
    var current = url
    repeat(MAX_REDIRECTS) {
      when (val answer = ask(current, followRedirects = !stayOnHost)) {
        is Answer.Moved -> current = redirectOnHost(current, answer.location)
        is Answer.Found -> return answer.content
        Answer.Missing -> return null
      }
    }
    throw DiscoveryException("$url has moved too many times")
  }

  private sealed interface Answer {
    class Found(
      val content: InputStream,
    ) : Answer

    class Moved(
      val location: String?,
    ) : Answer

    data object Missing : Answer
  }

  private fun ask(
    url: String,
    followRedirects: Boolean,
  ): Answer {
    if (!url.startsWith("https://")) throw IOException("$url is not secure")
    val connection = connect(URI(url))
    connection.connectTimeout = TIMEOUT_MS
    connection.readTimeout = TIMEOUT_MS
    // Java follows these to any other secure address, but never to an insecure one.
    connection.instanceFollowRedirects = followRedirects
    // GitHub refuses requests that do not say what they are from.
    connection.setRequestProperty("User-Agent", "packslip-store")
    var isOpen = false
    try {
      val status = connection.responseCode
      return when {
        status == HttpURLConnection.HTTP_OK -> {
          val content =
            object : FilterInputStream(connection.inputStream) {
              override fun close() {
                super.close()
                connection.disconnect()
              }
            }
          isOpen = true
          Answer.Found(content)
        }

        status == HttpURLConnection.HTTP_NOT_FOUND -> {
          Answer.Missing
        }

        status in REDIRECTS && !followRedirects -> {
          Answer.Moved(connection.getHeaderField("Location"))
        }

        connection.getHeaderField("X-RateLimit-Remaining") == "0" -> {
          throw IOException("GitHub will not answer any more questions for now: try again later")
        }

        else -> {
          throw IOException("$url answered with $status")
        }
      }
    } finally {
      if (!isOpen) connection.disconnect()
    }
  }

  private companion object {
    private const val TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 10
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
  }
}
