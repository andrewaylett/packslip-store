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

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.IOException

/** A release as GitHub describes it. None of this is signed. */
internal data class GitHubRelease(
  val tag: String,
  val isDraft: Boolean,
  /** Whether its owner calls it one, whatever its version looks like. */
  val isPrerelease: Boolean,
  /** Where to download each of the release's files, by name. */
  val assets: Map<String, String>,
)

internal class GitHubReleases(
  private val fetcher: Fetcher,
) {
  /**
   * The repository's full name, as its owner spells it, or null if there is no such repository. If
   * it has been renamed, this is the new name.
   */
  fun fullName(repository: GitHubRepository): String? =
    fetchJson(repository.api)?.let { read { JsonFields(it).string("full_name") } }

  /** Every release, in no useful order, or null if there is no such repository. */
  fun all(repository: GitHubRepository): List<GitHubRelease>? {
    val releases = mutableListOf<GitHubRelease>()
    var page = 1
    do {
      val url = "${repository.api}/releases?per_page=$PAGE_SIZE&page=$page"
      val json = fetchJson(url) ?: return null
      val found = read { (json as? JsonArray ?: invalid("it is not a list")).map(::release) }
      releases += found
      page++
    } while (found.size == PAGE_SIZE)
    return releases
  }

  /** The release that the repository's owner recommends, if any. */
  fun latest(repository: GitHubRepository): GitHubRelease? =
    fetchJson("${repository.api}/releases/latest")?.let { read { release(it) } }

  private val GitHubRepository.api
    get() = "https://api.github.com/repos/$owner/$name"

  private fun release(json: JsonElement): GitHubRelease {
    val fields = JsonFields(json)
    return GitHubRelease(
      tag = fields.string("tag_name"),
      isDraft = fields.optionalBoolean("draft") ?: false,
      isPrerelease = fields.optionalBoolean("prerelease") ?: false,
      assets =
        fields
          .list("assets") { asset, path ->
            JsonFields(asset, path).let { it.string("name") to it.string("browser_download_url") }
          }.toMap(),
    )
  }

  private fun fetchJson(url: String): JsonElement? =
    fetcher.fetch(url)?.let { read { Json.parseToJsonElement(it.decodeToString()) } }

  private fun <T> read(block: () -> T): T =
    try {
      block()
    } catch (e: SerializationException) {
      throw IOException("GitHub's answer is not JSON", e)
    } catch (e: InvalidStatementException) {
      throw IOException("GitHub's answer makes no sense: ${e.message}", e)
    }

  private companion object {
    private const val PAGE_SIZE = 100
  }
}
