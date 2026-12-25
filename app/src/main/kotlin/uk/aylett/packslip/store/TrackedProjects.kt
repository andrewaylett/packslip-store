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
import uk.aylett.packslip.Version
import uk.aylett.packslip.selectApk
import java.time.Instant

data class TrackedProject(
  val reference: ProjectReference,
  val installed: InstalledApp? = null,
  val status: ReleaseStatus = ReleaseStatus.Unknown,
  /** What has been available since the last update. */
  val seen: List<Sighting> = emptyList(),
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
  ) : ReleaseStatus {
    val sha256: String
      get() = release.statement.digests.getValue(apk.name)

    /**
     * Whether to warn the user that few people can have tried it. This goes by when it was signed,
     * as everything in a project that has just been added would be new to us.
     */
    val isRecent: Boolean
      get() = release.signedAt > Instant.now() - Sighting.MINIMUM_AGE
  }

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
 * @param findAmong finds the newest release that this device can use out of the versions given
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
  private val findAmong: (
    Set<Version>,
    ProjectReference,
    AcceptedRelease?,
    (ReleaseStatement) -> Boolean,
  ) -> VerifiedRelease?,
  private val now: () -> Instant = Instant::now,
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
        val old = same.firstOrNull() ?: TrackedProject(reference)
        others + old.copy(reference = reference, status = ReleaseStatus.Checking)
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
      val status = withContext(Dispatchers.IO) { findStatus(project) }
      if (status is ReleaseStatus.Available) {
        change { projects ->
          projects.map {
            if (it.reference == reference) {
              it.copy(status = status, seen = it.seen.with(status, it.installed?.version, now()))
            } else {
              it
            }
          }
        }.join()
      } else {
        setStatus(reference, status)
      }
    }

  fun checkAll(): Job =
    scope.launch {
      loading.join()
      state.value.forEach { check(it.reference) }
    }

  /**
   * Updates whatever the user has installed, except to releases that need their approval, or that
   * we have only just seen.
   */
  fun updateAll(): Job =
    scope.launch {
      loading.join()
      // One at a time, as nobody is waiting.
      for (reference in state.value.filter(::isInstalled).map(TrackedProject::reference)) {
        check(reference).join()
        val status = findUpdate(reference) ?: continue
        if (status.changes.isEmpty()) {
          install(reference).join()
        } else {
          onApprovalNeeded(reference.project)
        }
      }
    }

  /**
   * What to update to: the latest, or something older if we have only just seen that. Null if there
   * is nothing for now, or we tried it not long ago.
   */
  private suspend fun findUpdate(reference: ProjectReference): ReleaseStatus.Available? {
    val project = find(reference) ?: return null
    val latest = project.status as? ReleaseStatus.Available ?: return null
    val now = now()
    val settled = project.seen.filter { it.hasSettled(now) }
    val update =
      if (settled.any { it.isOf(latest) }) {
        latest
      } else {
        withContext(Dispatchers.IO) { findOlderStatus(project, latest, settled) }
      }
    if (update is ReleaseStatus.Available) {
      val sighting = settled.first { it.isOf(update) }
      if (sighting.wasJustTried(now)) return null
      change { projects ->
        projects.map { other ->
          if (other.reference == reference) {
            other.copy(
              seen = other.seen.map { if (it == sighting) it.copy(lastTried = now) else it },
            )
          } else {
            other
          }
        }
      }.join()
    }
    // The user may have started to install the latest while we were looking.
    if (update == null || find(reference)?.status != latest) return null
    setStatus(reference, update)
    return update as? ReleaseStatus.Available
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
        if (it.isFor(name)) {
          it.copy(
            installed = app,
            status = ReleaseStatus.UpToDate,
            seen = it.seen.filter { sighting -> sighting.version > app.version },
          )
        } else {
          it
        }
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
      val installed = project.installed
      val found = findRelease(project.reference, installed?.accepted, ::isUsable)
      // This includes older versions, which a project may go back to recommending. Android would
      // refuse to install one over a newer one.
      if (
        installed != null &&
        found.release.statement.version <= installed.version &&
        isPresent(installed.packageName)
      ) {
        ReleaseStatus.UpToDate
      } else {
        statusOf(found.release, installed, found.skippedRecommendation)
      }
    } catch (e: Exception) {
      failure(e)
    }

  /** The newest of [settled] that [latest] replaced, or null if there is nothing to install. */
  private fun findOlderStatus(
    project: TrackedProject,
    latest: ReleaseStatus.Available,
    settled: List<Sighting>,
  ): ReleaseStatus? {
    val installed = project.installed ?: return null
    // The project may have gone back to recommending an older version, so newer ones do not count.
    val older =
      settled.filter {
        it.version > installed.version && it.version < latest.release.statement.version
      }
    if (older.isEmpty()) return null
    return try {
      findAmong(
        older.map(Sighting::version).toSet(),
        project.reference,
        installed.accepted,
      ) { statement ->
        val selection = statement.selectApk()
        selection is Selection.Selected &&
          older.any {
            it.version == statement.version &&
              it.sha256 == statement.digests[selection.artifact.name]
          }
      }?.let { statusOf(it, installed, skippedRecommendation = null) }
    } catch (e: Exception) {
      failure(e)
    }
  }

  private fun statusOf(
    release: VerifiedRelease,
    installed: InstalledApp?,
    skippedRecommendation: String?,
  ): ReleaseStatus =
    when (val selection = release.statement.selectApk()) {
      is Selection.Selected -> {
        ReleaseStatus.Available(
          release,
          selection.artifact,
          skippedRecommendation,
          installed?.accepted?.changesIn(release).orEmpty(),
        )
      }

      else -> {
        ReleaseStatus.Failed("${release.statement.version} has more than one APK for this device")
      }
    }

  private fun isUsable(statement: ReleaseStatement) = statement.selectApk() != Selection.NoMatch

  private fun ReleaseStatement.selectApk() = artifacts.selectApk(Build.SUPPORTED_ABIS.toList())

  private fun failure(e: Exception): ReleaseStatus {
    if (e is CancellationException) throw e
    return ReleaseStatus.Failed(e.message ?: e.toString())
  }
}
