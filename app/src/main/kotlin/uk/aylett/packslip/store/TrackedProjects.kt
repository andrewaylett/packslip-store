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

import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseFinder
import uk.aylett.packslip.Selection
import uk.aylett.packslip.selectApk

data class TrackedProject(
  val reference: ProjectReference,
  val status: ReleaseStatus = ReleaseStatus.Unknown,
)

sealed interface ReleaseStatus {
  data object Unknown : ReleaseStatus

  data object Checking : ReleaseStatus

  /** A genuine release has an APK for this device. */
  data class Available(
    val version: String,
    val skippedRecommendation: String?,
  ) : ReleaseStatus

  data class Failed(
    val reason: String,
  ) : ReleaseStatus
}

/**
 * The projects that the user asked for.
 *
 * This belongs to the process and not to a screen, as installing and updating carry on without one.
 *
 * @param finder is only called when it is needed, as reading Sigstore's trusted root is slow
 * @param scope has to use the main thread, which is what stops changes from overlapping
 */
class TrackedProjects(
  private val store: TrackedProjectStore,
  private val scope: CoroutineScope,
  finder: () -> ReleaseFinder,
) {
  private val finder by lazy(finder)
  private val saving = Mutex()
  private val state = MutableStateFlow<List<TrackedProject>>(emptyList())
  val all: StateFlow<List<TrackedProject>> = state.asStateFlow()

  private val loading =
    scope.launch {
      state.value = withContext(Dispatchers.IO) { store.load() }.map { TrackedProject(it) }
    }

  /** Asking for a project again replaces it, which is how to change the version. */
  fun add(reference: ProjectReference) {
    change { projects ->
      projects.filterNot { it.reference.project.isSameAs(reference.project) } +
        TrackedProject(reference)
    }
    scope.launch { check(reference) }
  }

  fun remove(reference: ProjectReference) {
    change { projects -> projects.filterNot { it.reference == reference } }
  }

  fun checkAll() {
    scope.launch {
      loading.join()
      state.value.forEach { launch { check(it.reference) } }
    }
  }

  private fun change(transform: (List<TrackedProject>) -> List<TrackedProject>) {
    scope.launch {
      loading.join()
      state.update(transform)
      // Whichever save goes last writes the latest state, so their order does not matter.
      saving.withLock {
        withContext(Dispatchers.IO) { store.save(state.value.map(TrackedProject::reference)) }
      }
    }
  }

  private suspend fun check(reference: ProjectReference) {
    loading.join()
    setStatus(reference, ReleaseStatus.Checking)
    setStatus(reference, withContext(Dispatchers.IO) { findRelease(reference) })
  }

  private fun setStatus(
    reference: ProjectReference,
    status: ReleaseStatus,
  ) {
    state.update { projects ->
      projects.map { if (it.reference == reference) it.copy(status = status) else it }
    }
  }

  private fun findRelease(reference: ProjectReference): ReleaseStatus =
    try {
      val abis = Build.SUPPORTED_ABIS.toList()
      val found = finder.find(reference) { it.artifacts.selectApk(abis) != Selection.NoMatch }
      val statement = found.release.statement
      if (statement.artifacts.selectApk(abis) is Selection.Selected) {
        ReleaseStatus.Available(statement.version.toString(), found.skippedRecommendation)
      } else {
        ReleaseStatus.Failed("${statement.version} has more than one APK for this device")
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      ReleaseStatus.Failed(e.message ?: e.toString())
    }
}
