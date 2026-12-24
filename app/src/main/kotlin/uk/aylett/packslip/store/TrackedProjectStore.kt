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
import uk.aylett.packslip.ProjectReference
import java.io.File
import java.io.FileNotFoundException

/** Remembers which projects the user asked for, as one reference on each line. */
class TrackedProjectStore(
  file: File,
) {
  private val file = AtomicFile(file)

  fun load(): List<ProjectReference> =
    try {
      file
        .readFully()
        .decodeToString()
        .lines()
        .filter(String::isNotEmpty)
        .map(ProjectReference::parse)
    } catch (_: FileNotFoundException) {
      emptyList()
    }

  fun save(references: List<ProjectReference>) {
    val stream = file.startWrite()
    try {
      stream.write(references.joinToString("") { "$it\n" }.toByteArray())
      file.finishWrite(stream)
    } catch (e: Throwable) {
      file.failWrite(stream)
      throw e
    }
  }
}
