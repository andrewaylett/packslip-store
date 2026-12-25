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
package uk.aylett.packslip.store

import org.json.JSONObject
import uk.aylett.packslip.Version
import java.time.Duration
import java.time.Instant

/** A version of a project's app that was available, and when we first knew of it. */
data class Sighting(
  val version: Version,
  /** The digest of the APK, as somebody could replace it without changing the version. */
  val sha256: String,
  val firstSeen: Instant,
  /** When we last tried to update to it without having been asked. */
  val lastTried: Instant? = null,
) {
  fun isOf(available: ReleaseStatus.Available) =
    version == available.release.statement.version && sha256 == available.sha256

  /** Whether everybody else has had long enough to notice if something is wrong with it. */
  fun hasSettled(now: Instant) = now >= firstSeen + MINIMUM_AGE

  /** An attempt from the future means that the clock was wrong, so says nothing. */
  fun wasJustTried(now: Instant) =
    lastTried != null && lastTried <= now && now < lastTried + RETRY_INTERVAL

  fun toJson(): JSONObject =
    JSONObject()
      .put("version", version.toString())
      .put("sha256", sha256)
      .put("firstSeen", firstSeen.toEpochMilli())
      .put("lastTried", lastTried?.toEpochMilli())

  companion object {
    val MINIMUM_AGE: Duration = Duration.ofDays(1)

    /** Each attempt may download the whole APK, or bother the user. */
    private val RETRY_INTERVAL = Duration.ofDays(1)

    fun fromJson(json: JSONObject) =
      Sighting(
        version = checkNotNull(Version.parse(json.getString("version"))),
        sha256 = json.getString("sha256"),
        firstSeen = Instant.ofEpochMilli(json.getLong("firstSeen")),
        lastTried =
          if (json.has("lastTried")) Instant.ofEpochMilli(json.getLong("lastTried")) else null,
      )
  }
}

/** Far more than we would see in the time that it takes for one to settle. */
private const val MAX_SIGHTINGS = 50

/** Adds what is available, unless we have seen it before, and forgets what is no longer news. */
fun List<Sighting>.with(
  available: ReleaseStatus.Available,
  installed: Version?,
  now: Instant,
): List<Sighting> {
  // Nobody can have seen it before it was signed, so if the clock says otherwise then it is slow.
  val seen = maxOf(now, available.release.signedAt)
  val new = Sighting(available.release.statement.version, available.sha256, seen)
  val old = find { it.isOf(available) } ?: new
  // If it was first seen in the future, then the clock was fast, and might have been so by years.
  val corrected = old.copy(firstSeen = minOf(old.firstSeen, seen))
  return (filter { it != old && (installed == null || it.version > installed) } + corrected)
    .takeLast(MAX_SIGHTINGS)
}
