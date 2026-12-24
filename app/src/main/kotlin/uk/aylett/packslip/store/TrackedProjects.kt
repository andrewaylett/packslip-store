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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uk.aylett.packslip.Artifact
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseFinder
import uk.aylett.packslip.Selection
import uk.aylett.packslip.TrustChange
import uk.aylett.packslip.VerifiedRelease
import uk.aylett.packslip.selectApk

data class TrackedProject(
  val reference: ProjectReference,
  val installed: InstalledApp? = null,
  val status: ReleaseStatus = ReleaseStatus.Unknown,
)

sealed interface ReleaseStatus {
  data object Unknown : ReleaseStatus

  data object Checking : ReleaseStatus

  /** A genuine release, with an APK for this device, is newer than what we installed. */
  data class Available(
    val release: VerifiedRelease,
    val apk: Artifact,
    val skippedRecommendation: String?,
    /** What the user has to approve before we may install it. */
    val changes: Set<TrustChange>,
  ) : ReleaseStatus

  data object Installing : ReleaseStatus

  data object UpToDate : ReleaseStatus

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
 * @param installApk hands over an APK, after which [onInstalled] or [onNotInstalled] is called
 * @param isPresent whether there is an app of this name on the device
 * @param scope has to use the main thread, which is what stops changes from overlapping
 */
class TrackedProjects(
  private val store: TrackedProjectStore,
  private val scope: CoroutineScope,
  private val installApk: (InstallRequest) -> Unit,
  private val isPresent: (String) -> Boolean,
  finder: () -> ReleaseFinder,
) {
  private val finder by lazy(finder)
  private val saving = Mutex()
  private val state = MutableStateFlow<List<TrackedProject>>(emptyList())
  val all: StateFlow<List<TrackedProject>> = state.asStateFlow()

  private val loading =
    scope.launch { state.value = withContext(Dispatchers.IO) { store.load() } }

  /** Asking for a project again replaces it, which is how to change the version. */
  fun add(reference: ProjectReference) {
    change { projects ->
      val (same, others) = projects.partition { it.isFor(reference.project) }
      others + TrackedProject(reference, same.firstOrNull()?.installed)
    }
    check(reference)
  }

  /** Forgets whom we trusted to sign the project, but leaves its app alone. */
  fun remove(reference: ProjectReference) {
    change { projects -> projects.filterNot { it.reference == reference } }
  }

  fun check(reference: ProjectReference): Job =
    scope.launch {
      loading.join()
      val project = find(reference) ?: return@launch
      if (project.status in BUSY) return@launch
      setStatus(reference, ReleaseStatus.Checking)
      setStatus(reference, withContext(Dispatchers.IO) { findRelease(project) })
    }

  fun checkAll(): Job =
    scope.launch {
      loading.join()
      state.value.forEach { check(it.reference) }
    }

  /** The user must have seen what is available, as this approves any changes in it. */
  fun install(reference: ProjectReference): Job =
    scope.launch {
      val project = find(reference) ?: return@launch
      val available = project.status as? ReleaseStatus.Available ?: return@launch
      setStatus(reference, ReleaseStatus.Installing)
      val request =
        InstallRequest(
          reference.project,
          available.release,
          available.apk,
          project.installed?.packageName,
        )
      try {
        withContext(Dispatchers.IO) { installApk(request) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        setStatus(reference, ReleaseStatus.Failed(e.message ?: e.toString()))
      }
    }

  fun onInstalled(
    name: ProjectName,
    app: InstalledApp,
  ): Job =
    change { projects ->
      projects.map {
        if (it.isFor(name)) it.copy(installed = app, status = ReleaseStatus.UpToDate) else it
      }
    }

  fun onNotInstalled(
    name: ProjectName,
    reason: String,
  ): Job =
    change { projects ->
      projects.map { if (it.isFor(name)) it.copy(status = ReleaseStatus.Failed(reason)) else it }
    }

  private fun change(transform: (List<TrackedProject>) -> List<TrackedProject>): Job =
    scope.launch {
      loading.join()
      state.update(transform)
      // Whichever save goes last writes the latest state, so their order does not matter.
      saving.withLock { withContext(Dispatchers.IO) { store.save(state.value) } }
    }

  private fun find(reference: ProjectReference) = state.value.find { it.reference == reference }

  private fun TrackedProject.isFor(project: ProjectName) = reference.project.isSameAs(project)

  private fun setStatus(
    reference: ProjectReference,
    status: ReleaseStatus,
  ) {
    state.update { projects ->
      projects.map { if (it.reference == reference) it.copy(status = status) else it }
    }
  }

  private fun findRelease(project: TrackedProject): ReleaseStatus =
    try {
      val abis = Build.SUPPORTED_ABIS.toList()
      val installed = project.installed
      val found =
        finder.find(project.reference, installed?.accepted) {
          it.artifacts.selectApk(abis) != Selection.NoMatch
        }
      val version = found.release.statement.version
      val selection =
        found.release.statement.artifacts
          .selectApk(abis)
      when {
        // This includes older versions, which a project may go back to recommending. Android would
        // refuse to install one over a newer one.
        installed != null && version <= installed.version && isPresent(installed.packageName) -> {
          ReleaseStatus.UpToDate
        }

        selection is Selection.Selected -> {
          ReleaseStatus.Available(
            found.release,
            selection.artifact,
            found.skippedRecommendation,
            installed?.accepted?.changesIn(found.release).orEmpty(),
          )
        }

        else -> {
          ReleaseStatus.Failed("$version has more than one APK for this device")
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      ReleaseStatus.Failed(e.message ?: e.toString())
    }

  private companion object {
    private val BUSY = setOf<ReleaseStatus>(ReleaseStatus.Checking, ReleaseStatus.Installing)
  }
}
