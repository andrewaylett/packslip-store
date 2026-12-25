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
 * The name of a project, such as `github.com/owner/repo` or `tool.example.com`.
 *
 * See <https://packslip.dev/release/v1/#project-names>.
 */
@JvmInline
public value class ProjectName private constructor(
  public val value: String,
) {
  /** The repository on GitHub that this names, or null if it is somewhere else. */
  public val repository: GitHubRepository?
    get() {
      val segments = value.split('/')
      return if (segments.first() == GITHUB && segments.size >= 3) {
        GitHubRepository(segments[1], segments[2])
      } else {
        null
      }
    }

  /** Which of a GitHub repository's tools this names, if it says. */
  public val subpath: String?
    get() =
      if (repository == null) {
        null
      } else {
        value
          .split('/')
          .drop(3)
          .joinToString("/")
          .ifEmpty { null }
      }

  /**
   * Where a project on its own domain publishes its [ReleaseList], or null if this is on a forge. A
   * forge decides who may sign for its projects, and does not serve their lists here.
   */
  internal val releaseListUrl: String?
    get() {
      val host = value.substringBefore('/')
      if (host in FORGES) return null
      return "https://$host/.well-known/packslip${value.drop(host.length)}.json"
    }

  /** Not equality, as GitHub ignores the case of a repository's name. */
  public fun isSameAs(other: ProjectName): Boolean {
    val ours = repository ?: return this == other
    val theirs = other.repository ?: return false
    return ours.owner.equals(theirs.owner, ignoreCase = true) &&
      ours.name.equals(theirs.name, ignoreCase = true) &&
      subpath == other.subpath
  }

  override fun toString(): String = value

  public companion object {
    private const val GITHUB = "github.com"
    private val FORGES = setOf(GITHUB, "gitlab.com")
    private val LABEL = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?")
    private val SEGMENT = Regex("[A-Za-z0-9._~-]+")

    private fun isValid(value: String): Boolean {
      val parts = value.split('/')
      val labels = parts.first().split('.')
      return labels.size > 1 &&
        labels.all(LABEL::matches) &&
        parts.drop(1).all { SEGMENT.matches(it) && it != "." && it != ".." }
    }

    /** Reads a full project name, as a manifest must give it, or returns null if it is not one. */
    public fun of(value: String): ProjectName? = if (isValid(value)) ProjectName(value) else null

    /**
     * Reads a name as mise does: a first segment without a dot cannot be a host, so it is the owner
     * of a repository on GitHub. Unlike mise, this ignores the host's case, as DNS does.
     *
     * @throws InvalidReferenceException if [text] does not name a project
     */
    public fun parse(text: String): ProjectName {
      val name = text.trim('/')
      val host = name.substringBefore('/')
      val value = if ('.' in host) host.lowercase() + name.drop(host.length) else "$GITHUB/$name"
      val segments = value.split('/')
      if (!isValid(value) || (segments.first() == GITHUB && segments.size < 3)) {
        throw InvalidReferenceException(
          "“$text” is not a project: use github.com/owner/repo, owner/repo or a host such as " +
            "tool.example.com",
        )
      }
      return ProjectName(value)
    }
  }
}

public data class GitHubRepository(
  val owner: String,
  val name: String,
)
