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
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.Artifact
import uk.aylett.packslip.FoundRelease
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseStatement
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

  data class Installing(
    val available: Available,
  ) : ReleaseStatus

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
 * @param correctCase spells a project's name as its owner does. It may fail.
 * @param findRelease finds the latest release that this device can use, given the last one accepted
 * @param installApk hands over an APK, after which [onInstalled] or [onNotInstalled] is called
 * @param isPresent whether there is an app of this name on the device
 * @param onApprovalNeeded is called if an update has to wait because it deserves less trust
 * @param scope has to use the main thread, which is what stops changes from overlapping
 */
class TrackedProjects(
  private val store: TrackedProjectStore,
  private val scope: CoroutineScope,
  private val installApk: (InstallRequest) -> Unit,
  private val isPresent: (String) -> Boolean,
  private val onApprovalNeeded: (ProjectName) -> Unit,
  private val correctCase: (ProjectName) -> ProjectName,
  private val findRelease:
    (ProjectReference, AcceptedRelease?, (ReleaseStatement) -> Boolean) -> FoundRelease,
) {
  private val saving = Mutex()
  private val state = MutableStateFlow<List<TrackedProject>>(emptyList())
  val all: StateFlow<List<TrackedProject>> = state.asStateFlow()

  private val loading =
    scope.launch { state.value = withContext(Dispatchers.IO) { store.load() } }

  /** Asking for a project again replaces it, which is how to change the version. */
  fun add(reference: ProjectReference): Job {
    val adding =
      change { projects ->
        val (same, others) = projects.partition { it.isFor(reference.project) }
        // This stops anything else from checking it before we have corrected its name.
        others +
          TrackedProject(reference, same.firstOrNull()?.installed, ReleaseStatus.Checking)
      }
    return scope.launch {
      adding.join()
      val corrected = reference.copy(project = withContext(Dispatchers.IO) { correct(reference) })
      change { projects ->
        projects.map {
          if (it.reference == reference) {
            it.copy(reference = corrected, status = ReleaseStatus.Unknown)
          } else {
            it
          }
        }
      }.join()
      check(corrected).join()
    }
  }

  private fun correct(reference: ProjectReference): ProjectName =
    try {
      correctCase(reference.project)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // The name works however it is spelt. Anything else that is wrong will also fail the check,
      // which can tell the user.
      reference.project
    }

  /** Forgets whom we trusted to sign the project, but leaves its app alone. */
  fun remove(reference: ProjectReference) {
    change { projects -> projects.filterNot { it.reference == reference } }
  }

  fun check(reference: ProjectReference): Job =
    scope.launch {
      loading.join()
      val project = find(reference) ?: return@launch
      if (project.status is ReleaseStatus.Checking || project.status is ReleaseStatus.Installing) {
        return@launch
      }
      setStatus(reference, ReleaseStatus.Checking)
      setStatus(reference, withContext(Dispatchers.IO) { findStatus(project) })
    }

  fun checkAll(): Job =
    scope.launch {
      loading.join()
      state.value.forEach { check(it.reference) }
    }

  /** Updates whatever the user has installed, except for releases that need their approval. */
  fun updateAll(): Job =
    scope.launch {
      loading.join()
      // One at a time, as nobody is waiting.
      for (reference in state.value.filter(::isInstalled).map(TrackedProject::reference)) {
        check(reference).join()
        val status = find(reference)?.status as? ReleaseStatus.Available ?: continue
        if (status.changes.isEmpty()) {
          install(reference).join()
        } else {
          onApprovalNeeded(reference.project)
        }
      }
    }

  private fun isInstalled(project: TrackedProject) =
    project.installed != null && isPresent(project.installed.packageName)

  /** The user must have seen what is available, as this approves any changes in it. */
  fun install(reference: ProjectReference): Job =
    scope.launch {
      val project = find(reference) ?: return@launch
      val available = project.status as? ReleaseStatus.Available ?: return@launch
      setStatus(reference, ReleaseStatus.Installing(available))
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

  /** The user may never answer, so let them start again. */
  fun onQuestionAsked(name: ProjectName) {
    state.update { projects ->
      projects.map {
        val status = it.status
        if (it.isFor(name) && status is ReleaseStatus.Installing) {
          it.copy(status = status.available)
        } else {
          it
        }
      }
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

  private fun findStatus(project: TrackedProject): ReleaseStatus =
    try {
      val abis = Build.SUPPORTED_ABIS.toList()
      val installed = project.installed
      val found =
        findRelease(project.reference, installed?.accepted) {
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
}
