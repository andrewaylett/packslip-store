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
import uk.aylett.packslip.ProjectReference
import java.io.File

@RunWith(AndroidJUnit4::class)
class TrackedProjectStoreTest {
  @get:Rule val folder = TemporaryFolder()

  private val store by lazy { TrackedProjectStore(File(folder.root, "projects")) }

  @Test
  fun startsEmpty() {
    assertEquals(emptyList<ProjectReference>(), store.load())
  }

  @Test
  fun remembersWhatWasSavedLast() {
    val references = listOf("owner/repo", "owner/tools/one@1.2").map(ProjectReference::parse)
    store.save(references.reversed() + ProjectReference.parse("owner/other"))
    store.save(references)
    assertEquals(references, store.load())
  }
}
