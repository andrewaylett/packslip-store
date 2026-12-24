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

/** The machine that an artifact has to run on, in Packslip's vocabulary. */
public data class Host(
  val os: String,
  val arch: String,
  /** Null if it is unknown, or if the OS does not have a choice of them. */
  val libc: String? = null,
)

public sealed interface Selection {
  public data class Selected(
    val artifact: Artifact,
  ) : Selection

  /** Nothing tells these two apart, which is the publisher's mistake. We must not guess. */
  public data class Ambiguous(
    val first: Artifact,
    val second: Artifact,
  ) : Selection

  public data object NoMatch : Selection
}

/**
 * Chooses the artifact for a host.
 *
 * See <https://packslip.dev/release/v1/#selecting-an-artifact>.
 *
 * @param formats what the caller can install, best first
 */
public fun List<Artifact>.selectFor(
  host: Host,
  formats: List<String>,
  variant: String? = null,
): Selection {
  val fitting =
    filter {
      (it.os == null || it.os == host.os) &&
        (it.arch == null || it.arch == host.arch) &&
        (it.libc == null || it.libc == host.libc) &&
        it.variant == variant &&
        it.format in formats
    }
  val ranking =
    compareByDescending<Artifact> { listOfNotNull(it.os, it.arch, it.libc).size }
      .thenBy { formats.indexOf(it.format) }
  val best = fitting.minWithOrNull(ranking) ?: return Selection.NoMatch
  val tied = fitting.firstOrNull { it !== best && ranking.compare(it, best) == 0 }
  return if (tied == null) Selection.Selected(best) else Selection.Ambiguous(best, tied)
}
