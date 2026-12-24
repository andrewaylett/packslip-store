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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import uk.aylett.packslip.BundleVerifier
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseFinder
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class TrackedProjectsTest {
  @get:Rule val folder = TemporaryFolder()

  /** Runs [block] as if in a process of its own, with no network. */
  private fun withProjects(block: suspend (TrackedProjects) -> Unit) =
    runBlocking {
      val job = Job()
      val projects =
        TrackedProjects(
          store = TrackedProjectStore(File(folder.root, "projects")),
          scope = CoroutineScope(job + Dispatchers.Main),
          installApk = {},
          isPresent = { true },
          finder = { ReleaseFinder({ throw IOException("offline") }, BundleVerifier.create()) },
        )
      withTimeout(30_000) { block(projects) }
      // Everything has to be saved before the next process starts.
      job.complete()
      job.join()
    }

  private suspend fun TrackedProjects.waitFor(vararg expected: TrackedProject) =
    assertEquals(expected.toList(), all.first { it == expected.toList() })

  @Test
  fun keepsProjectsForNextTime() {
    val old = ProjectReference.parse("owner/repo@1")
    val new = ProjectReference.parse("Owner/Repo@2")
    withProjects {
      it.add(old)
      it.waitFor(TrackedProject(old, status = OFFLINE))
      it.add(new)
      it.waitFor(TrackedProject(new, status = OFFLINE))
    }
    withProjects {
      it.waitFor(TrackedProject(new))
      it.checkAll()
      it.waitFor(TrackedProject(new, status = OFFLINE))
      it.remove(new)
      it.waitFor()
    }
  }

  @Test
  fun remembersWhatWasInstalled() {
    withProjects {
      it.add(reference)
      it.waitFor(TrackedProject(reference, status = OFFLINE))
      it.onInstalled(reference.project, installed("1.0.0"))
      it.waitFor(TrackedProject(reference, installed("1.0.0"), ReleaseStatus.UpToDate))
      it.onNotInstalled(reference.project, "no room")
      it.waitFor(TrackedProject(reference, installed("1.0.0"), ReleaseStatus.Failed("no room")))
    }
    withProjects {
      it.waitFor(TrackedProject(reference, installed("1.0.0")))
      // Asking for another version is not a reason to forget whom to trust.
      val pinned = ProjectReference.parse("owner/repo@1")
      it.add(pinned)
      it.waitFor(TrackedProject(pinned, installed("1.0.0"), OFFLINE))
    }
  }

  private companion object {
    private val OFFLINE = ReleaseStatus.Failed("offline")
  }
}
