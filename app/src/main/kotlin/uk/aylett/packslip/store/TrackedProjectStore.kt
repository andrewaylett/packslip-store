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

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import uk.aylett.packslip.AcceptedList
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.Version
import java.io.File
import java.io.FileNotFoundException

/** What we installed for a project. It may since have been uninstalled. */
data class InstalledApp(
  val packageName: String,
  val version: Version,
  /** What to compare the next release with, unless we did not install this ourselves. */
  val accepted: AcceptedRelease?,
) {
  fun toJson(): JSONObject =
    JSONObject()
      .put("package", packageName)
      .put("version", version.toString())
      .put("accepted", accepted?.let { JSONObject(it.toJson()) })

  companion object {
    fun fromJson(json: JSONObject) =
      InstalledApp(
        packageName = json.getString("package"),
        version = checkNotNull(Version.parse(json.getString("version"))),
        accepted = json.optJSONObject("accepted")?.let { AcceptedRelease.fromJson(it.toString()) },
      )
  }
}

/** Remembers which projects the user asked for, and what we installed for them. */
class TrackedProjectStore(
  file: File,
) {
  private val file = AtomicFile(file)

  fun load(): List<TrackedProject> {
    val content =
      try {
        file.readFully().decodeToString()
      } catch (_: FileNotFoundException) {
        return emptyList()
      }
    val projects = JSONArray(content)
    return List(projects.length()) { index ->
      val project = projects.getJSONObject(index)
      TrackedProject(
        reference = ProjectReference.parse(project.getString("reference")),
        installed = project.optJSONObject("installed")?.let(InstalledApp::fromJson),
        seen =
          project.optJSONArray("seen")?.let { seen ->
            List(seen.length()) { Sighting.fromJson(seen.getJSONObject(it)) }
          } ?: emptyList(),
        reportedFailure = project.optString("reportedFailure").ifEmpty { null },
        acceptedList = project.optJSONObject("list")?.let { AcceptedList.fromJson(it.toString()) },
        automaticUpdates = project.optBoolean("automaticUpdates", true),
      )
    }
  }

  fun save(projects: List<TrackedProject>) {
    val json = JSONArray()
    for (project in projects) {
      json.put(
        JSONObject()
          .put("reference", project.reference.toString())
          .put("installed", project.installed?.toJson())
          .put("seen", JSONArray(project.seen.map(Sighting::toJson)))
          .put("reportedFailure", project.reportedFailure)
          .put("list", project.acceptedList?.let { JSONObject(it.toJson()) })
          .put("automaticUpdates", project.automaticUpdates),
      )
    }
    val stream = file.startWrite()
    try {
      stream.write(json.toString().toByteArray())
      file.finishWrite(stream)
    } catch (e: Throwable) {
      file.failWrite(stream)
      throw e
    }
  }
}
