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

/**
 * A version, as [semver 2.0.0](https://semver.org/spec/v2.0.0.html) defines it.
 *
 * Comparing two versions ignores their build metadata but equality does not, so versions that
 * compare as the same are not always equal.
 */
public class Version private constructor(
  private val text: String,
  private val core: List<Long>,
  private val prerelease: List<String>,
) : Comparable<Version> {
  public val isPrerelease: Boolean
    get() = prerelease.isNotEmpty()

  override fun compareTo(other: Version): Int =
    compareEach(core, other.core, Long::compareTo)
      ?: when {
        // A version comes after its own prereleases.
        isPrerelease != other.isPrerelease -> {
          if (isPrerelease) -1 else 1
        }

        else -> {
          compareEach(prerelease, other.prerelease, ::compareIdentifiers)
            ?: prerelease.size.compareTo(other.prerelease.size)
        }
      }

  /**
   * Whether this is one of the versions that a request such as `1.2` or `1.2.0-beta` asks for.
   *
   * See <https://packslip.dev/release/v1/#matching-a-request>.
   */
  internal fun matches(request: String): Boolean {
    val withoutBuild = text.substringBefore('+')
    return text == request ||
      withoutBuild == request ||
      // Prereleases have to be asked for.
      (withoutBuild.startsWith("$request.") && (!isPrerelease || '-' in request))
  }

  override fun equals(other: Any?): Boolean = other is Version && text == other.text

  override fun hashCode(): Int = text.hashCode()

  override fun toString(): String = text

  public companion object {
    private val SEPARATORS = setOf('/', '-', '_', '@')
    private const val NUMBER = "(0|[1-9][0-9]*)"
    private const val IDENTIFIER = "(?:0|[1-9][0-9]*|[0-9]*[a-zA-Z-][0-9a-zA-Z-]*)"
    private val SEMVER =
      Regex(
        "$NUMBER\\.$NUMBER\\.$NUMBER" +
          "(?:-($IDENTIFIER(?:\\.$IDENTIFIER)*))?" +
          "(?:\\+[0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*)?",
      )

    /** Reads a version that has to be semver already, or returns null if it is not. */
    public fun parse(text: String): Version? {
      val match = SEMVER.matchEntire(text) ?: return null
      val (major, minor, patch, prerelease) = match.destructured
      return Version(
        text = text,
        // A number too long to count with is not a version that anybody meant.
        core = listOf(major, minor, patch).map { it.toLongOrNull() ?: return null },
        prerelease = if (prerelease.isEmpty()) emptyList() else prerelease.split('.'),
      )
    }

    /**
     * Works out which version a tag names, or null if it does not name one.
     *
     * This allows a project's releases to be listed without fetching each manifest. The manifest
     * has the last word: refuse a release if its version is not the one that its tag names.
     *
     * See <https://packslip.dev/release/v1/#tags>.
     */
    public fun fromTag(
      tag: String,
      project: ProjectName,
    ): Version? =
      sequence {
        val subpath = project.subpath
        if (subpath != null) {
          yieldAll(tag.withoutPrefix(subpath))
          yieldAll(tag.withoutPrefix(subpath.substringAfterLast('/')))
        }
        val repository = project.repository
        if (repository != null) {
          yieldAll(tag.withoutPrefix(repository.name, ignoreCase = true))
        }
        yield(tag)
      }.firstNotNullOfOrNull { parseLoosely(it.removePrefix("v")) }

    private fun String.withoutPrefix(
      prefix: String,
      ignoreCase: Boolean = false,
    ): List<String> =
      if (startsWith(prefix, ignoreCase) && getOrNull(prefix.length) in SEPARATORS) {
        listOf(substring(prefix.length + 1))
      } else {
        emptyList()
      }

    /** Allows for a missing patch number and for leading zeros, neither of which semver does. */
    private fun parseLoosely(text: String): Version? {
      val end = text.indexOfAny(charArrayOf('-', '+')).takeIf { it >= 0 } ?: text.length
      val numbers = text.substring(0, end).split('.')
      if (numbers.size !in 2..3 || numbers.any { it.isEmpty() }) return null
      val core = numbers.map { it.trimStart('0').ifEmpty { "0" } }
      return parse((core + List(3 - core.size) { "0" }).joinToString(".") + text.substring(end))
    }

    private fun compareIdentifiers(
      a: String,
      b: String,
    ): Int {
      val aIsNumber = a.all(Char::isDigit)
      val bIsNumber = b.all(Char::isDigit)
      return when {
        // With no leading zeros the longer number is the larger, however long it is.
        aIsNumber && bIsNumber -> compareValuesBy(a, b, { it.length }, { it })

        aIsNumber != bIsNumber -> if (aIsNumber) -1 else 1

        else -> a.compareTo(b)
      }
    }

    /** The first difference between two lists, or null if one is the start of the other. */
    private fun <T> compareEach(
      a: List<T>,
      b: List<T>,
      comparison: (T, T) -> Int,
    ): Int? = a.zip(b, comparison).firstOrNull { it != 0 }
  }
}
