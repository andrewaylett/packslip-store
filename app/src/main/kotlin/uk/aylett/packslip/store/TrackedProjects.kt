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
import uk.aylett.packslip.AcceptedList
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.Artifact
import uk.aylett.packslip.FoundRelease
import uk.aylett.packslip.ListedRelease
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseStatement
import uk.aylett.packslip.Selection
import uk.aylett.packslip.TrustChange
import uk.aylett.packslip.VerifiedList
import uk.aylett.packslip.VerifiedRelease
import uk.aylett.packslip.Version
import uk.aylett.packslip.selectApk
import java.io.IOException
import java.time.Instant

data class TrackedProject(
  val reference: ProjectReference,
  val installed: InstalledApp? = null,
  val status: ReleaseStatus = ReleaseStatus.Unknown,
  /** What has been available since the last update. */
  val seen: List<Sighting> = emptyList(),
  /** What was wrong when we last told the user that an automatic update had failed. */
  val reportedFailure: String? = null,
  /** The last list of releases that we trusted, if the project has to have one. */
  val acceptedList: AcceptedList? = null,
  /** What the project's list says about the installed version, if it has been withdrawn. */
  val withdrawal: ListedRelease? = null,
  /** Whether we may install updates without being asked. We look for them either way. */
  val automaticUpdates: Boolean = true,
) {
  /** Whether this is our own project, which is always listed. */
  val isOwn: Boolean
    get() = reference.project.isSameAs(OWN_PROJECT.project)
}

/** Where our own releases come from. */
val OWN_PROJECT = ProjectReference.parse("packslip:aylett/packslip-store")

/**
 * This app, as it is on the device.
 *
 * @param version null for a development build
 */
data class OwnApp(
  val packageName: String,
  val version: Version?,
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
    /** The list that describes the release, if it came from one. */
    val list: VerifiedList? = null,
    /** Who signed it, if the user has not accepted them before and the project's name is no guide. */
    val newSigner: String? = null,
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
    /** Whether it will go on happening until somebody does something about it. */
    val isLasting: Boolean = false,
  ) : ReleaseStatus
}

/**
 * The projects that the user asked for.
 *
 * This belongs to the process and not to a screen, as installing and updating carry on without one.
 *
 * @param correctCase spells a project's name as its owner does. It may fail.
 * @param findList finds the project's list of releases, if it has to have one, given the last one
 *   accepted
 * @param findRelease finds the latest release that this device can use, given the last one accepted
 * @param findAmong finds the newest release that this device can use out of the versions given
 * @param installApk hands over an APK, after which [onInstalled] or [onNotInstalled] is called
 * @param isPresent whether there is an app of this name on the device
 * @param onApprovalNeeded is called if an update has to wait because it deserves less trust
 * @param onUpdateFailed is told why an automatic update failed, unless that might pass by itself.
 *   This happens once for each problem, and not every day until it is solved.
 * @param scope has to use the main thread, which is what stops changes from overlapping
 * @param ownApp if given, its project is listed even though the user never asked for it
 */
class TrackedProjects(
  private val store: TrackedProjectStore,
  private val scope: CoroutineScope,
  private val installApk: (InstallRequest) -> Unit,
  private val isPresent: (String) -> Boolean,
  private val onApprovalNeeded: (ProjectName) -> Unit,
  private val onUpdateFailed: (ProjectName, String) -> Unit,
  private val correctCase: (ProjectName) -> ProjectName,
  private val findList: (ProjectName, AcceptedList?) -> VerifiedList?,
  private val findRelease: (
    ProjectReference,
    AcceptedRelease?,
    VerifiedList?,
    (ReleaseStatement) -> Boolean,
  ) -> FoundRelease,
  private val findAmong: (
    Set<Version>,
    ProjectReference,
    AcceptedRelease?,
    VerifiedList?,
    (ReleaseStatement) -> Boolean,
  ) -> VerifiedRelease?,
  private val now: () -> Instant = Instant::now,
  private val ownApp: OwnApp? = null,
) {
  private val saving = Mutex()
  private val state = MutableStateFlow<List<TrackedProject>>(emptyList())
  val all: StateFlow<List<TrackedProject>> = state.asStateFlow()

  private val loading =
    scope.launch {
      val loaded = withContext(Dispatchers.IO) { store.load() }
      state.value = ownApp?.let { loaded.including(it) } ?: loaded
    }

  /**
   * Adds our own project if it is missing, and notes which version of it is running. That may not be
   * one that we installed, but whatever we trusted to sign the last one that we did still counts.
   */
  private fun List<TrackedProject>.including(app: OwnApp): List<TrackedProject> {
    val listed = find(TrackedProject::isOwn)
    val project = listed ?: TrackedProject(OWN_PROJECT)
    val version = app.version
    val current =
      if (version == null) {
        project
      } else {
        project.copy(
          installed = InstalledApp(app.packageName, version, project.installed?.accepted),
          seen = project.seen.filter { it.version > version },
        )
      }
    return if (listed == null) listOf(current) + this else map { if (it == listed) current else it }
  }

  /** Asking for a project again replaces it, which is how to change the version. */
  fun add(reference: ProjectReference): Job {
    val adding =
      change { projects ->
        val (same, others) = projects.partition { it.isFor(reference.project) }
        val known = same.firstOrNull() ?: TrackedProject(reference)
        // This stops anything else from checking it before we have corrected its name.
        others + known.copy(reference = reference, status = ReleaseStatus.Checking)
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

  /**
   * Forgets whom we trusted to sign the project, but leaves its app alone. Our own project stays.
   */
  fun remove(reference: ProjectReference) {
    change { projects -> projects.filterNot { it.reference == reference && !it.isOwn } }
  }

  fun setAutomaticUpdates(
    reference: ProjectReference,
    enabled: Boolean,
  ): Job =
    change { projects ->
      projects.map {
        if (it.reference == reference) it.copy(automaticUpdates = enabled) else it
      }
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

  /**
   * Accepts a list even if nothing is installed from it, or somebody could show us an older one that
   * still has a release which has since been withdrawn.
   */
  private fun remember(
    reference: ProjectReference,
    list: VerifiedList,
  ): Job =
    change { projects ->
      projects.map { project ->
        if (project.reference == reference) {
          val installed = project.installed?.version
          project.copy(
            acceptedList = AcceptedList(list),
            withdrawal = list.list.releases.find { it.isWithdrawn && it.version == installed },
          )
        } else {
          project
        }
      }
    }

  fun checkAll(): Job =
    scope.launch {
      loading.join()
      state.value.forEach { check(it.reference) }
    }

  /**
   * Checks whatever the user has installed, and updates what they let us, except to releases that
   * need their approval, or that we have only just seen.
   */
  fun updateAll(): Job =
    scope.launch {
      loading.join()
      // One at a time, as nobody is waiting.
      for (reference in state.value.filter(::isInstalled).map(TrackedProject::reference)) {
        check(reference).join()
        val isWanted = find(reference)?.automaticUpdates == true
        val update = if (isWanted) findUpdate(reference) else null
        val project = find(reference) ?: continue
        when (val status = project.status) {
          is ReleaseStatus.Available -> {
            // The user may have switched it off while we were looking.
            if (status == update && project.automaticUpdates) {
              // The last attempt at this version may have failed, and this one may do so again.
              if (project.reportedFailure != status.version) forgetFailure(project)
              if (status.changes.isEmpty()) {
                install(reference, isAutomatic = true).join()
              } else {
                onApprovalNeeded(reference.project)
              }
            }
          }

          is ReleaseStatus.Failed -> {
            if (status.isLasting) report(reference.project, status.reason, status.reason)
          }

          ReleaseStatus.UpToDate -> {
            forgetFailure(project)
          }

          ReleaseStatus.Unknown, ReleaseStatus.Checking, is ReleaseStatus.Installing -> {}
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

  private val ReleaseStatus.Available.version
    get() = release.statement.version.toString()

  /** @param failure tells this problem apart from others, even if [reason] varies */
  private suspend fun report(
    name: ProjectName,
    failure: String,
    reason: String,
  ) {
    if (state.value.none { it.isFor(name) && it.reportedFailure != failure }) return
    onUpdateFailed(name, reason)
    change { projects ->
      projects.map { if (it.isFor(name)) it.copy(reportedFailure = failure) else it }
    }.join()
  }

  /** If it comes back, it is news again. */
  private suspend fun forgetFailure(project: TrackedProject) {
    if (project.reportedFailure == null) return
    change { projects ->
      projects.map {
        if (it.reference == project.reference) it.copy(reportedFailure = null) else it
      }
    }.join()
  }

  private fun isInstalled(project: TrackedProject) =
    project.installed != null && isPresent(project.installed.packageName)

  /**
   * The user must have seen what is available, as this approves any changes in it.
   *
   * @param isAutomatic whether the user might not know about this, so has to be told if it fails
   */
  fun install(
    reference: ProjectReference,
    isAutomatic: Boolean = false,
  ): Job =
    scope.launch {
      val project = find(reference) ?: return@launch
      val available = project.status as? ReleaseStatus.Available ?: return@launch
      setStatus(reference, ReleaseStatus.Installing(available))
      available.list?.let { remember(reference, it).join() }
      val request =
        InstallRequest(
          reference.project,
          available.release,
          available.apk,
          project.installed?.packageName,
          isAutomatic,
        )
      try {
        withContext(Dispatchers.IO) { installApk(request) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val failure = failure(e)
        setStatus(reference, failure)
        if (isAutomatic && failure.isLasting) {
          report(reference.project, available.version, failure.reason)
        }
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
      projects.map { project ->
        if (project.isFor(name)) {
          project.copy(
            installed = app,
            reportedFailure = null,
            status = ReleaseStatus.UpToDate,
            seen = project.seen.filter { it.version > app.version },
            withdrawal = null,
          )
        } else {
          project
        }
      }
    }

  /** @param failedUpdate the version, if it is one that the user has to be told about */
  fun onNotInstalled(
    name: ProjectName,
    reason: String,
    failedUpdate: Version? = null,
  ): Job =
    scope.launch {
      val status = ReleaseStatus.Failed(reason, isLasting = failedUpdate != null)
      change { projects ->
        projects.map { if (it.isFor(name)) it.copy(status = status) else it }
      }.join()
      if (failedUpdate != null) report(name, failedUpdate.toString(), reason)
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

  private suspend fun findStatus(project: TrackedProject): ReleaseStatus =
    try {
      val installed = project.installed
      val list = findList(project.reference.project, project.acceptedList)
      if (list != null && project.listChangesIn(list).isEmpty()) {
        remember(project.reference, list).join()
      }
      val found = findRelease(project.reference, installed?.accepted, list, ::isUsable)
      // This includes older versions, which a project may go back to recommending. Android would
      // refuse to install one over a newer one.
      if (
        installed != null &&
        found.release.statement.version <= installed.version &&
        isPresent(installed.packageName)
      ) {
        ReleaseStatus.UpToDate
      } else {
        statusOf(project, found.release, list, found.skippedRecommendation)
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
        latest.list,
      ) { statement ->
        val selection = statement.selectApk()
        selection is Selection.Selected &&
          older.any {
            it.version == statement.version &&
              it.sha256 == statement.digests[selection.artifact.name]
          }
      }?.let { statusOf(project, it, latest.list, skippedRecommendation = null) }
    } catch (e: Exception) {
      failure(e)
    }
  }

  private fun statusOf(
    project: TrackedProject,
    release: VerifiedRelease,
    list: VerifiedList?,
    skippedRecommendation: String?,
  ): ReleaseStatus =
    when (val selection = release.statement.selectApk()) {
      is Selection.Selected -> {
        ReleaseStatus.Available(
          release,
          selection.artifact,
          skippedRecommendation,
          project.changesIn(release) + project.listChangesIn(list),
          list,
          newSigner =
            release.statement.identity.keyId
              .takeIf { list != null && project.installed == null },
        )
      }

      else -> {
        ReleaseStatus.Failed(
          "${release.statement.version} has more than one APK for this device",
          isLasting = true,
        )
      }
    }

  private fun TrackedProject.changesIn(release: VerifiedRelease) =
    installed?.accepted?.changesIn(release).orEmpty()

  private fun TrackedProject.listChangesIn(list: VerifiedList?) =
    list?.let { acceptedList?.changesIn(it) }.orEmpty()

  private fun isUsable(statement: ReleaseStatement) = statement.selectApk() != Selection.NoMatch

  private fun ReleaseStatement.selectApk() = artifacts.selectApk(Build.SUPPORTED_ABIS.toList())

  /** Whatever we could not find out, or not download, may well work tomorrow. */
  private fun failure(e: Exception): ReleaseStatus.Failed {
    if (e is CancellationException) throw e
    return ReleaseStatus.Failed(e.message ?: e.toString(), isLasting = e !is IOException)
  }
}
