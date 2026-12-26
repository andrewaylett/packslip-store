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

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import uk.aylett.packslip.AcceptedList
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.Version
import java.io.File
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class TrackedProjectStoreTest {
  @get:Rule val folder = TemporaryFolder()

  private val store by lazy { TrackedProjectStore(File(folder.root, "projects")) }

  @Test
  fun startsEmpty() {
    assertEquals(emptyList<TrackedProject>(), store.load())
  }

  @Test
  fun readsWhatOlderVersionsSaved() {
    File(folder.root, "projects").writeText("""[{"reference":"packslip:github.com/owner/repo"}]""")
    assertEquals(listOf(TrackedProject(reference)), store.load())
  }

  @Test
  fun remembersWhatWasSavedLast() {
    val projects =
      listOf(
        TrackedProject(
          reference,
          installed("1.0.0"),
          seen =
            listOf(
              Sighting(Version.parse("1.1.0")!!, "abc", Instant.EPOCH),
              Sighting(Version.parse("1.2.0")!!, "def", Instant.EPOCH, Instant.ofEpochMilli(5)),
            ),
          reportedFailure = "1.1.0",
          automaticUpdates = false,
        ),
        TrackedProject(ProjectReference.parse("owner/tools/one@1.2")),
        TrackedProject(ProjectReference.parse("example.com"), acceptedList = AcceptedList(list())),
      )
    store.save(projects.reversed() + TrackedProject(ProjectReference.parse("owner/other")))
    store.save(projects)
    assertEquals(projects, store.load())
  }
}
