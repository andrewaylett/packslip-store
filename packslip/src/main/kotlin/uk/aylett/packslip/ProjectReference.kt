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
 * What a user types to name a project, in the form that mise accepts for an install:
 * `packslip:github.com/owner/repo`, `packslip:owner/repo` or `packslip:tool.example.com`, with an
 * optional `@version`.
 */
public data class ProjectReference(
  val project: ProjectName,
  /** The version asked for, or null for whatever the publisher recommends. */
  val version: String? = null,
) {
  override fun toString(): String = "$PREFIX$project" + if (version == null) "" else "@$version"

  public companion object {
    private const val PREFIX = "packslip:"

    /**
     * The prefix is optional here, because this app has no other kind of name to confuse it with.
     *
     * @throws InvalidReferenceException if [text] does not name a project
     */
    public fun parse(text: String): ProjectReference {
      val reference = text.trim().removePrefix(PREFIX)
      if ('[' in reference) {
        throw InvalidReferenceException("mise's options in square brackets are not supported")
      }
      val name = reference.substringBefore('@')
      val version = reference.substringAfter('@', "latest")
      if (version.isEmpty()) {
        throw InvalidReferenceException("There is no version after the @")
      }
      return ProjectReference(ProjectName.parse(name), version.takeUnless { it == "latest" })
    }
  }
}

public class InvalidReferenceException(
  message: String,
) : IllegalArgumentException(message)
