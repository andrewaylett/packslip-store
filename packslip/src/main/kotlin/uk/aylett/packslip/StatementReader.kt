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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

private const val STATEMENT_TYPE = "https://in-toto.io/Statement/v1"
private const val RELEASE_PREDICATE_TYPE = "https://packslip.dev/release/v1"
private const val LIST_PREDICATE_TYPE = "https://packslip.dev/releases/v1"

private val SHA256 = Regex("[0-9a-f]{64}")
private val SHA512 = Regex("[0-9a-f]{128}")
private val TOKEN = Regex("[a-z0-9][a-z0-9_.-]*")
private val MINIMUM = Regex("[0-9][A-Za-z0-9.+-]*")
private val LIBRARY = Regex("""[^/\\\x00-\x20\x7f]+""")
private val RFC3339 =
  Regex("""(\d{4}-\d{2}-\d{2})[Tt ](\d{2}:\d{2}:)(\d{2})(\.\d{1,9})?([Zz]|[+-]\d{2}:\d{2})""")

/** Formats that are a single executable, so have no paths inside them. */
private val BARE_FORMATS = setOf("raw", "gz", "xz", "zst", "bz2")

/**
 * An artifact with the parts that only matter for checking the statement: this app never runs a
 * command line, but a statement that contradicts itself is still refused.
 */
internal class DeclaredArtifact(
  val artifact: Artifact,
  val bins: List<Bin>,
  val requiredLibraries: List<String>,
  val requiredCommands: List<RequiredCommand>,
) {
  val isBare: Boolean
    get() = artifact.format in BARE_FORMATS

  /** What is inside a bare artifact: the file itself, once any compression is undone. */
  val bareFileName: String
    get() =
      if (artifact.format ==
        "raw"
      ) {
        artifact.name
      } else {
        artifact.name.removeSuffix(".${artifact.format}")
      }
}

internal class Bin(
  val path: String,
  name: String,
) {
  val name: String = commandName(name)
}

internal class RequiredCommand(
  val name: String,
  val minimum: String?,
)

/** What every kind of statement has. */
private class Envelope(
  json: String,
  predicateType: String,
  description: String,
) {
  /** The SHA-256 of everything that the statement is about, by name. */
  val digests: Map<String, String>
  val predicate: JsonFields

  init {
    val element =
      try {
        Json.parseToJsonElement(json)
      } catch (e: SerializationException) {
        throw InvalidStatementException("The statement is not JSON", e)
      }
    val statement = JsonFields(element)
    // These come first, so that another kind of statement is refused for being that.
    statement.string("_type").let { checkThat(it == STATEMENT_TYPE) { "_type is “$it”" } }
    statement.string("predicateType").let {
      checkThat(it == predicateType) { "“$it” is not $description" }
    }
    digests = readDigests(statement)
    predicate = statement.fields("predicate")
    checkExtensions(predicate)
  }
}

internal fun readReleaseList(json: String): ReleaseList {
  val envelope = Envelope(json, LIST_PREDICATE_TYPE, "a release list")
  val predicate = envelope.predicate
  val expiresAt = predicate.timestamp("expires_at")
  checkThat(predicate.timestamp("generated_at") < expiresAt) { "The list expires before it starts" }
  val releases =
    predicate.requiredList("releases") { item, path ->
      readListedRelease(JsonFields(item, path), envelope.digests)
    }
  checkUnique(releases.map { it.version }) { "The version $it is listed twice" }
  val recommended = predicate.optionalString("latest")?.let(::readVersion)
  checkThat(recommended == null || releases.any { it.version == recommended }) {
    "The list recommends $recommended, which is not in it"
  }
  return ReleaseList(
    project = readProject(predicate),
    expiresAt = expiresAt,
    sequence = predicate.size("sequence"),
    recommended = recommended,
    releases = releases,
    identity = readIdentity(predicate.fields("identity")),
    anyDigest = envelope.digests.values.firstOrNull() ?: invalid("The list is about nothing"),
  )
}

private fun readListedRelease(
  fields: JsonFields,
  digests: Map<String, String>,
): ListedRelease {
  checkExtensions(fields)
  readEvidence(fields)
  fields.optionalBoolean("security")
  fields.timestamp("published_at")
  val version = readVersion(fields.string("version"))
  val url = fields.string("packslip")
  val status = fields.optionalString("status")
  checkThat(status == null || status == "yanked") { "“$status” is not a status of a release" }
  return ListedRelease(
    version = version,
    tag = fields.optionalString("tag"),
    bundleUrl = url,
    bundleDigest = digests[url] ?: invalid("The list has no digest for $version"),
    isWithdrawn = status != null,
    withdrawalReason = fields.optionalString("status_reason"),
  )
}

internal fun readStatement(json: String): ReleaseStatement {
  val envelope = Envelope(json, RELEASE_PREDICATE_TYPE, "a release")
  val digests = envelope.digests
  val predicate = envelope.predicate
  val source = predicate.optionalFields("source")
  source?.string("repo")

  val declared = predicate.requiredList("artifacts", ::readArtifact)
  checkArtifacts(declared, digests.keys)
  val assets =
    ResourceChecker(declared, digests.keys, hasCommit = source?.optionalString("commit") != null)
      .check(predicate)
  val described = declared.mapTo(mutableSetOf()) { it.artifact.name } + assets
  digests.keys.forEach { checkThat(it in described) { "Nothing describes the file “$it”" } }

  readEvidence(predicate)

  return ReleaseStatement(
    project = readProject(predicate),
    version = readVersion(predicate.string("version")),
    publishedAt = predicate.timestamp("published_at"),
    tag = source?.optionalString("tag"),
    notesUrl = predicate.optionalString("notes_url"),
    artifacts = declared.map { it.artifact },
    digests = digests,
    identity = readIdentity(predicate.fields("identity")),
    isRepackaged = readIsRepackaged(predicate),
  )
}

private fun readProject(predicate: JsonFields): ProjectName {
  val project = predicate.string("project")
  return ProjectName.of(project) ?: invalid("“$project” is not a project name")
}

private fun readVersion(text: String): Version =
  Version.parse(text) ?: invalid("The version “$text” is not semver")

/** We have no use for this, but it still has to make sense. */
private fun readEvidence(fields: JsonFields) {
  fields.list("evidence") { item, path ->
    JsonFields(item, path).run {
      string("kind")
      optionalString("detail")
    }
  }
}

private fun readDigests(statement: JsonFields): Map<String, String> {
  val subjects =
    statement.requiredList("subject") { item, path ->
      val subject = JsonFields(item, path)
      val name = subject.string("name")
      val digest = subject.fields("digest")
      val sha256 = digest.string("sha256")
      checkThat(SHA256.matches(sha256)) { "The SHA-256 of “$name” is malformed" }
      digest.optionalString("sha512")?.let {
        checkThat(SHA512.matches(it)) { "The SHA-512 of “$name” is malformed" }
      }
      name to sha256
    }
  checkUnique(subjects.map { it.first }) { "The file “$it” is listed twice" }
  return subjects.toMap()
}

private fun readArtifact(
  json: JsonElement,
  path: String,
): DeclaredArtifact {
  val fields = JsonFields(json, path)
  checkExtensions(fields)
  val requires = fields.optionalFields("requires")
  // Versions that we cannot compare are a reason to warn, not to refuse.
  requires?.optionalString("os_min")
  requires?.optionalString("glibc_min")
  return DeclaredArtifact(
    artifact =
      Artifact(
        name = fields.string("name"),
        size = fields.size("size"),
        format = fields.token("format") ?: invalid("$path has no format, so nothing can select it"),
        os = fields.token("os"),
        arch = fields.token("arch"),
        libc = fields.token("libc"),
        variant = fields.token("variant"),
        url = fields.optionalString("url"),
        provenance = fields.strings("provenance").toSet(),
      ),
    bins = fields.list("bin", ::readBin),
    requiredLibraries = requires?.takeUnless { it.isNull("libs") }?.strings("libs").orEmpty(),
    requiredCommands =
      requires
        ?.list("bin") { item, at ->
          JsonFields(item, at).run { RequiredCommand(string("name"), optionalString("min")) }
        }.orEmpty(),
  )
}

/** Either a path, which names a command after the file, or an object that gives both. */
private fun readBin(
  json: JsonElement,
  path: String,
): Bin {
  val bin =
    if (json is JsonPrimitive) {
      json.asString(path).let { Bin(it, it.substringAfterLast('/')) }
    } else {
      JsonFields(json, path).run { Bin(string("path"), string("name")) }
    }
  checkThat(bin.path.isNotEmpty() && bin.name.isNotEmpty() && '/' !in bin.name) {
    "$path does not name a command"
  }
  // One “.exe” has gone already.
  checkThat(commandName(bin.name) == bin.name) { "$path names a command ending in .exe" }
  return bin
}

private fun checkArtifacts(
  declared: List<DeclaredArtifact>,
  files: Set<String>,
) {
  checkThat(declared.isNotEmpty()) { "The release has no artifacts" }
  checkUnique(declared.map { it.artifact.name }) { "The artifact “$it” is listed twice" }
  checkUnique(declared.map { it.artifact.run { listOf(os, arch, libc, variant, format) } }) {
    "Nothing tells two of the artifacts apart"
  }
  val provided = declared.flatMapTo(mutableSetOf()) { artifact -> artifact.bins.map { it.name } }
  for (item in declared) {
    val name = item.artifact.name
    checkThat(name in files) { "The artifact “$name” has no digest" }
    checkThat(!item.isBare || item.bins.all { it.path == item.bareFileName }) {
      "The artifact “$name” is a bare executable, so cannot contain any others"
    }
    checkThat(
      item.requiredLibraries.all(LIBRARY::matches),
    ) { "“$name” requires a malformed library" }
    checkUnique(item.requiredLibraries) { "“$name” requires “$it” twice" }
    checkUnique(item.requiredCommands.map { it.name }) { "“$name” requires “$it” twice" }
    for (command in item.requiredCommands) {
      checkThat(LIBRARY.matches(command.name) && commandName(command.name) == command.name) {
        "“$name” requires a malformed command"
      }
      checkThat(command.minimum == null || MINIMUM.matches(command.minimum)) {
        "“$name” requires a malformed version of “${command.name}”"
      }
      checkThat(
        command.name !in provided,
      ) { "“$name” requires “${command.name}”, which it provides" }
    }
  }
}

private fun readIdentity(fields: JsonFields): SignerIdentity {
  val scheme =
    fields.string("scheme").let { value ->
      SignerIdentity.Scheme.entries.find { it.value == value }
        ?: invalid("“$value” is not a way of signing")
    }
  val keyId = fields.string("key_id")
  val issuer = fields.optionalString("issuer")
  if (scheme == SignerIdentity.Scheme.KEYLESS) {
    checkThat(
      keyId.isNotEmpty() && !issuer.isNullOrEmpty(),
    ) { "The signer's identity is incomplete" }
  }
  return SignerIdentity(scheme, keyId, issuer, fields.optionalBoolean("pin_workflow") ?: true)
}

private fun readIsRepackaged(predicate: JsonFields): Boolean {
  if (!predicate.has("attested_by")) return false
  return when (val value = predicate.string("attested_by")) {
    "vendor" -> false
    "repackager" -> true
    else -> invalid("“$value” cannot attest to a release")
  }
}

private fun JsonFields.timestamp(key: String): Instant {
  val text = string(key)
  return readTimestamp(text) ?: invalid("“$text” is not an RFC 3339 time")
}

private fun readTimestamp(text: String): Instant? {
  val (date, minutes, seconds, fraction, offset) =
    RFC3339.matchEntire(text)?.destructured ?: return null
  // RFC 3339 has leap seconds and java.time does not.
  val second = if (seconds == "60") "59" else seconds
  return try {
    OffsetDateTime.parse("${date}T$minutes$second$fraction${offset.uppercase()}").toInstant()
  } catch (_: DateTimeException) {
    null
  }
}

internal fun JsonFields.token(key: String): String? =
  optionalString(key)?.also { checkThat(TOKEN.matches(it)) { "“$it” is not a valid $key" } }

internal fun checkExtensions(fields: JsonFields) {
  checkThat("" !in fields.map("extensions")) { "An extension has no name" }
}

/** A command as it is typed. Windows adds the “.exe” itself. */
internal fun commandName(name: String): String =
  if (name.endsWith(".exe", ignoreCase = true)) name.dropLast(".exe".length) else name

private fun <T> checkUnique(
  items: List<T>,
  message: (T) -> String,
) {
  val seen = mutableSetOf<T>()
  items.forEach { item -> checkThat(seen.add(item)) { message(item) } }
}
