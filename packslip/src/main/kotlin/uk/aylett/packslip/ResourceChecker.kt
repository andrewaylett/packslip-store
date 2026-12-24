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

import kotlinx.serialization.json.JsonElement

/**
 * Checks what a release ships besides its artifacts, such as completions and man pages.
 *
 * None of it is any use on Android, so nothing is kept. We only refuse the statements that every
 * other consumer would refuse.
 *
 * See <https://packslip.dev/release/v1/#resources>.
 */
internal class ResourceChecker(
  private val artifacts: List<DeclaredArtifact>,
  private val files: Set<String>,
  private val hasCommit: Boolean,
) {
  private val commands = artifacts.flatMapTo(mutableSetOf()) { item -> item.bins.map { it.name } }

  /** Returns the names of the files that the resources describe. */
  fun check(predicate: JsonFields): Set<String> =
    predicate.list("resources", ::checkResource).filterNotNullTo(mutableSetOf())

  private fun checkResource(
    json: JsonElement,
    path: String,
  ): String? {
    val resource = Resource(JsonFields(json, path), path)
    checkThat(resource.kind.isNotEmpty()) { "$path has no kind" }
    checkScope(resource)
    checkSource(resource)
    checkKind(resource)
    return resource.asset
  }

  private fun checkScope(resource: Resource) {
    if (resource.artifact == null) return
    val fits =
      artifacts.any {
        it.artifact.name == resource.artifact &&
          (resource.os == null || resource.os == it.artifact.os) &&
          (resource.arch == null || resource.arch == it.artifact.arch) &&
          (resource.libc == null || resource.libc == it.artifact.libc) &&
          (resource.archive == null || !it.isBare)
      }
    checkThat(fits) { "${resource.path} cannot belong to the artifact “${resource.artifact}”" }
  }

  private fun checkSource(resource: Resource) {
    val path = resource.path
    val sources = listOfNotNull(resource.archive, resource.asset, resource.repo, resource.program)
    checkThat(sources.size == 1) { "$path must have exactly one source" }
    listOfNotNull(resource.archive, resource.repo).forEach {
      checkThat(it.split('/').none { part -> part.isEmpty() || part == ".." }) {
        "$path has an unsafe path"
      }
    }
    checkThat(resource.asset == null || resource.asset in files) { "$path has no digest" }
    checkThat(resource.repo == null || hasCommit) { "$path does not say which commit it is from" }
    checkThat(resource.program == null || isCommand(resource.program)) {
      "$path runs something that is not in the release"
    }
    checkThat(resource.env.isEmpty() || resource.program != null) { "$path has nothing to run" }
    checkThat(resource.env.keys.none { it.isEmpty() || '=' in it || '\u0000' in it }) {
      "$path has a malformed environment variable"
    }
    checkThat(!resource.hasUrl || resource.asset != null) { "$path has a URL for something else" }
  }

  private fun checkKind(resource: Resource) {
    val path = resource.path
    when (resource.kind) {
      "completion" -> {
        checkCommand(resource)
        checkCompletion(resource)
      }

      "man" -> {
        checkCommand(resource)
      }

      "cli-spec" -> {
        checkThat(resource.format != null && resource.bin != null && isCommand(resource.bin)) {
          "$path does not say what it describes"
        }
      }

      "skill" -> {
        checkThat(!resource.name.isNullOrEmpty() && '/' !in resource.name) { "$path has no name" }
      }

      "app" -> {
        checkThat(resource.archive != null) { "$path must be in an archive" }
      }

      "sbom" -> {
        checkThat(resource.format != null && resource.program == null) { "$path must be a file" }
      }
    }
  }

  private fun checkCommand(resource: Resource) {
    checkThat(if (resource.bin == null) commands.size <= 1 else isCommand(resource.bin)) {
      "${resource.path} does not say which command it is for"
    }
  }

  private fun checkCompletion(resource: Resource) {
    val path = resource.path
    val shells = resource.shells + listOfNotNull(resource.shell)
    checkThat(shells.all(SHELL::matches)) { "$path has a malformed shell" }
    if (resource.program == null) {
      checkThat(
        resource.shell != null && resource.shells.isEmpty(),
      ) { "$path must be for one shell" }
    } else {
      checkThat(
        resource.shell == null && resource.shells.isNotEmpty(),
      ) { "$path must list its shells" }
      checkThat((resource.exec + resource.env.values).any { "{shell}" in it }) {
        "$path does not use the shell's name"
      }
    }
  }

  private fun isCommand(name: String) = commandName(name) in commands

  private class Resource(
    fields: JsonFields,
    val path: String,
  ) {
    val kind = fields.string("kind")
    val artifact = fields.optionalString("artifact")
    val os = fields.token("os")
    val arch = fields.token("arch")
    val libc = fields.token("libc")
    val archive = fields.optionalString("archive")
    val asset = fields.optionalString("asset")
    val repo = fields.optionalString("repo")
    val exec = fields.strings("exec")
    val program = exec.firstOrNull()
    val env = fields.stringMap("env")
    val hasUrl = fields.optionalString("url") != null
    val shell = fields.optionalString("shell")
    val shells = fields.strings("shells")
    val format = fields.optionalString("format")
    val bin = fields.optionalString("bin")
    val name = fields.optionalString("name")

    init {
      checkExtensions(fields)
    }
  }

  private companion object {
    val SHELL = Regex("[a-z0-9_-]+")
  }
}
