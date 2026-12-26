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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import uk.aylett.packslip.AcceptedList
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.FoundRelease
import uk.aylett.packslip.ListedRelease
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.ReleaseStatement
import uk.aylett.packslip.TrustChange
import uk.aylett.packslip.VerificationException
import uk.aylett.packslip.VerifiedList
import uk.aylett.packslip.VerifiedRelease
import uk.aylett.packslip.Version
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class TrackedProjectsTest {
  @get:Rule val folder = TemporaryFolder()

  private val installs = CopyOnWriteArrayList<String>()
  private val approvals = CopyOnWriteArrayList<ProjectName>()
  private val failures = CopyOnWriteArrayList<String>()

  @Volatile private var now = Instant.parse("2027-01-01T00:00:00Z")

  /** Runs [block] as if in a process of its own. */
  private fun withProjects(
    correctCase: (ProjectName) -> ProjectName = { throw IOException("offline") },
    findList: () -> VerifiedList? = { null },
    findRelease: () -> FoundRelease = { throw IOException("offline") },
    findAmong: (Set<Version>, (ReleaseStatement) -> Boolean) -> VerifiedRelease? = { _, _ -> null },
    ownApp: OwnApp? = null,
    block: suspend (TrackedProjects) -> Unit,
  ) = runBlocking {
    val job = Job()
    val projects =
      TrackedProjects(
        store = TrackedProjectStore(File(folder.root, "projects")),
        scope = CoroutineScope(job + Dispatchers.Main),
        installApk = {
          installs +=
            it.release.statement.version
              .toString()
        },
        isPresent = { true },
        onApprovalNeeded = { approvals += it },
        onUpdateFailed = { _, reason -> failures += reason },
        correctCase = correctCase,
        findList = { _, _ -> findList() },
        findRelease = { _, _, _, _ -> findRelease() },
        findAmong = { versions, _, _, _, isUsable -> findAmong(versions, isUsable) },
        now = { now },
        ownApp = ownApp,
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
  fun correctsTheCaseOfAProject() {
    val entered = ProjectReference.parse("Owner/Repo@1")
    val corrected = ProjectReference.parse("owner/repo@1")
    withProjects(correctCase = { corrected.project }) {
      it.add(entered).join()
      it.waitFor(TrackedProject(corrected, status = OFFLINE))
      it.add(entered).join()
      it.waitFor(TrackedProject(corrected, status = OFFLINE))
    }
    withProjects { it.waitFor(TrackedProject(corrected)) }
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

  private fun running(version: String) = OwnApp("com.example.store", Version.parse(version))

  private fun own(
    version: String,
    accepted: AcceptedRelease? = null,
  ) = InstalledApp("com.example.store", Version.parse(version)!!, accepted)

  @Test
  fun alwaysListsItself() {
    val listed = TrackedProject(OWN_PROJECT, own("1.0.0"))
    withProjects(ownApp = running("1.0.0")) {
      it.waitFor(listed)
      it.remove(OWN_PROJECT)
      it.add(reference).join()
      it.waitFor(listed, TrackedProject(reference, status = OFFLINE))
    }
    // What was saved has no signer to compare with.
    withProjects { it.waitFor(listed, TrackedProject(reference)) }
  }

  @Test
  fun addsItselfToAnExistingList() {
    withProjects { it.add(reference).join() }
    withProjects(ownApp = running("1.0.0")) {
      it.waitFor(TrackedProject(OWN_PROJECT, own("1.0.0")), TrackedProject(reference))
    }
  }

  @Test
  fun doesNotListItselfTwice() {
    val added = ProjectReference.parse("Aylett/Packslip-Store@1")
    withProjects { it.add(added).join() }
    withProjects(ownApp = running("1.0.0")) {
      it.waitFor(TrackedProject(added, own("1.0.0")))
    }
  }

  @Test
  fun keepsWhomItTrustedWhenItsVersionChanges() {
    val accepted = installed("1.0.0").accepted
    withProjects(ownApp = running("1.0.0")) {
      it.onInstalled(OWN_PROJECT.project, own("1.0.0", accepted)).join()
    }
    // As if the user had installed it by hand.
    withProjects(ownApp = running("1.1.0")) {
      it.waitFor(TrackedProject(OWN_PROJECT, own("1.1.0", accepted)))
    }
  }

  @Test
  fun doesNotOfferItsOwnVersionAgain() {
    withProjects(findRelease = { FoundRelease(release("1.0.0")) }, ownApp = running("1.0.0")) {
      it.check(OWN_PROJECT).join()
      it.waitFor(TrackedProject(OWN_PROJECT, own("1.0.0"), ReleaseStatus.UpToDate))
    }
  }

  @Test
  fun doesNotClaimAVersionForADevelopmentBuild() {
    withProjects(ownApp = running("development")) { it.waitFor(TrackedProject(OWN_PROJECT)) }
  }

  private suspend fun TrackedProjects.addInstalled() {
    add(reference).join()
    onInstalled(reference.project, installed("1.0.0")).join()
  }

  private suspend fun TrackedProjects.updateAfter(wait: Duration) {
    now += wait
    updateAll().join()
  }

  /** As if whatever came of the last attempt had left things as they were. */
  private suspend fun TrackedProjects.failToInstall() =
    onNotInstalled(reference.project, "no room").join()

  @Test
  fun updatesWhatIsInstalledOnceItHasBeenSeenForADay() {
    withProjects(findRelease = { FoundRelease(release("1.1.0")) }) {
      it.add(ProjectReference.parse("owner/not-installed")).join()
      it.addInstalled()
      it.updateAll().join()
      it.updateAfter(Duration.ofHours(23))
      assertEquals(emptyList<String>(), installs)
    }
    // It must not start again just because we did.
    withProjects(findRelease = { FoundRelease(release("1.1.0")) }) {
      it.updateAfter(Duration.ofHours(1))
    }
    assertEquals(listOf("1.1.0"), installs)
    assertEquals(emptyList<ProjectName>(), approvals)
  }

  @Test
  fun leavesAnAppWithAutomaticUpdatesOffToTheUser() {
    val changed =
      release("1.1.0").let { it.copy(statement = it.statement.copy(isRepackaged = true)) }
    var latest = release("1.1.0")
    withProjects(findRelease = { FoundRelease(latest) }) {
      it.addInstalled()
      it.setAutomaticUpdates(reference, false).join()
      it.updateAll().join()
      it.updateAfter(Duration.ofDays(1))
      // It is still offered.
      assertTrue(
        it.all.value
          .single()
          .status is ReleaseStatus.Available,
      )
      latest = changed
      it.updateAfter(Duration.ofDays(1))
    }
    assertEquals(emptyList<String>(), installs)
    assertEquals(emptyList<ProjectName>(), approvals)
    // It stays off until the user says otherwise, and then what we saw meanwhile counts.
    latest = release("1.1.0")
    withProjects(findRelease = { FoundRelease(latest) }) {
      it.updateAll().join()
      assertEquals(emptyList<String>(), installs)
      it.setAutomaticUpdates(reference, true).join()
      it.updateAll().join()
    }
    assertEquals(listOf("1.1.0"), installs)
  }

  @Test
  fun doesNotMakeTheUserWait() {
    withProjects(findRelease = { FoundRelease(release("1.1.0")) }) {
      it.addInstalled()
      it.check(reference).join()
      it.install(reference).join()
    }
    assertEquals(listOf("1.1.0"), installs)
  }

  @Test
  fun triesAnUpdateOnlyOnceADay() {
    withProjects(findRelease = { FoundRelease(release("1.1.0")) }) {
      it.addInstalled()
      it.updateAll().join()
      it.updateAfter(Duration.ofDays(1))
      it.failToInstall()
      it.updateAfter(Duration.ofHours(6))
      assertEquals(listOf("1.1.0"), installs)
      it.updateAfter(Duration.ofHours(18))
    }
    assertEquals(listOf("1.1.0", "1.1.0"), installs)
  }

  @Test
  fun updatesToAnOlderReleaseWhileTheLatestIsNew() {
    var latest = release("1.1.0")
    val asked = mutableListOf<Set<Version>>()
    withProjects(
      findRelease = { FoundRelease(latest) },
      findAmong = { versions, isUsable ->
        asked += versions
        release("1.1.0").takeIf { isUsable(it.statement) }
      },
    ) {
      it.addInstalled()
      it.updateAll().join()
      latest = release("1.2.0")
      it.updateAfter(Duration.ofHours(20))
      assertEquals(emptyList<String>(), installs)
      it.updateAfter(Duration.ofHours(4))
    }
    assertEquals(listOf("1.1.0"), installs)
    assertEquals(listOf(setOf(Version.parse("1.1.0"))), asked)
  }

  @Test
  fun startsTheWaitAgainIfTheApkIsReplaced() {
    val original = release("1.1.0")
    var latest = original
    withProjects(findRelease = { FoundRelease(latest) }) {
      it.addInstalled()
      it.updateAll().join()
      latest =
        original.copy(statement = original.statement.copy(digests = mapOf(apk.name to "00")))
      it.updateAfter(Duration.ofDays(1))
      assertEquals(emptyList<String>(), installs)
      it.updateAfter(Duration.ofDays(1))
    }
    assertEquals(listOf("1.1.0"), installs)
  }

  @Test
  fun recoversFromAClockThatWasFast() {
    withProjects(findRelease = { FoundRelease(release("1.1.0")) }) {
      now += Duration.ofDays(1000)
      // This sees the release for the first time.
      it.addInstalled()
      it.updateAfter(Duration.ofDays(-1000))
      assertEquals(emptyList<String>(), installs)
      it.updateAfter(Duration.ofDays(1))
    }
    assertEquals(listOf("1.1.0"), installs)
  }

  @Test
  fun waitsForADayAfterSigningEvenIfTheClockWasSlow() {
    val signedAt = now
    withProjects(findRelease = { FoundRelease(release("1.1.0", signedAt)) }) {
      now -= Duration.ofDays(1000)
      // This sees the release for the first time.
      it.addInstalled()
      it.updateAfter(Duration.ofDays(1000))
      assertEquals(emptyList<String>(), installs)
      it.updateAfter(Duration.ofDays(1))
    }
    assertEquals(listOf("1.1.0"), installs)
  }

  @Test
  fun leavesAnUpdateThatDeservesLessTrustToTheUser() {
    val changed =
      release("1.1.0").let { it.copy(statement = it.statement.copy(isRepackaged = true)) }
    withProjects(findRelease = { FoundRelease(changed) }) {
      it.addInstalled()
      it.updateAll().join()
      assertEquals(emptyList<ProjectName>(), approvals)
      it.updateAfter(Duration.ofDays(1))
      // Once is enough to be told about it.
      it.updateAfter(Duration.ofHours(6))
    }
    assertEquals(emptyList<String>(), installs)
    assertEquals(listOf(reference.project), approvals)
  }

  @Test
  fun doesNotGoBackToAnOlderRelease() {
    withProjects(findRelease = { FoundRelease(release("0.9.0")) }) {
      it.add(reference).join()
      it.onInstalled(reference.project, installed("1.0.0")).join()
      it.updateAll().join()
      it.waitFor(TrackedProject(reference, installed("1.0.0"), ReleaseStatus.UpToDate))
    }
    assertEquals(emptyList<String>(), installs)
  }

  @Test
  fun saysOnceWhenAnUpdateCannotBeTrusted() {
    fun check(findRelease: () -> FoundRelease) =
      withProjects(findRelease = findRelease) { it.updateAll().join() }
    withProjects {
      it.add(reference).join()
      it.onInstalled(reference.project, installed("1.0.0")).join()
    }
    repeat(2) { check { throw VerificationException("forged") } }
    assertEquals(listOf("forged"), failures)
    // Not knowing is no sign that it has been solved.
    check { throw IOException("offline") }
    check { throw VerificationException("forged") }
    assertEquals(listOf("forged"), failures)
    check { FoundRelease(release("1.0.0")) }
    check { throw VerificationException("forged") }
    assertEquals(listOf("forged", "forged"), failures)
  }

  @Test
  fun saysOnceWhenAVersionCannotBeInstalled() {
    fun update(version: String) =
      withProjects(findRelease = { FoundRelease(release(version)) }) {
        it.updateAll().join()
        it.updateAfter(Duration.ofDays(1))
        it.onNotInstalled(reference.project, "no $version", Version.parse(version)).join()
      }
    withProjects {
      it.add(reference).join()
      it.onInstalled(reference.project, installed("1.0.0")).join()
    }
    repeat(2) { update("1.1.0") }
    update("1.2.0")
    assertEquals(listOf("1.1.0", "1.1.0", "1.2.0"), installs)
    assertEquals(listOf("no 1.1.0", "no 1.2.0"), failures)
  }

  @Test
  fun saysWhenAnOlderUpdateCannotBeTrusted() {
    var latest = release("1.1.0")
    withProjects(
      findRelease = { FoundRelease(latest) },
      findAmong = { _, _ -> throw VerificationException("forged") },
    ) {
      it.addInstalled()
      it.updateAll().join()
      latest = release("1.2.0")
      it.updateAfter(Duration.ofDays(1))
      it.updateAfter(Duration.ofHours(6))
    }
    assertEquals(emptyList<String>(), installs)
    assertEquals(listOf("forged"), failures)
  }

  @Test
  fun leavesFailuresOnScreenIfTheUserIsThere() {
    withProjects(findRelease = { throw VerificationException("forged") }) {
      it.add(reference).join()
      it.onInstalled(reference.project, installed("1.0.0")).join()
      it.check(reference).join()
      val failed = ReleaseStatus.Failed("forged", isLasting = true)
      it.waitFor(TrackedProject(reference, installed("1.0.0"), failed))
    }
    assertEquals(emptyList<String>(), failures)
  }

  @Test
  fun remembersAListEvenIfNothingComesOfIt() {
    val expected =
      TrackedProject(onDomain, status = OFFLINE, acceptedList = AcceptedList(list(sequence = 2)))
    withProjects(findList = { list(sequence = 2) }) {
      it.add(onDomain).join()
      it.waitFor(expected)
    }
    withProjects { it.waitFor(expected.copy(status = ReleaseStatus.Unknown)) }
  }

  @Test
  fun asksBeforeTrustingAListThatSomethingElseSigned() {
    val changed = list(sequence = 2, signer = "https://github.com/owner/repo/other.yml@v1")
    var found = list()
    withProjects(findList = { found }, findRelease = { FoundRelease(release("1.1.0")) }) {
      it.add(onDomain).join()
      it.onInstalled(onDomain.project, installed("1.0.0")).join()
      found = changed
      it.updateAfter(Duration.ofDays(1))
      val waiting = it.all.value.single()
      assertEquals(emptyList<String>(), installs)
      assertEquals(listOf(onDomain.project), approvals)
      assertEquals(AcceptedList(list()), waiting.acceptedList)
      assertEquals(setOf(TrustChange.LIST), (waiting.status as ReleaseStatus.Available).changes)

      it.install(onDomain).join()
      assertEquals(listOf("1.1.0"), installs)
      assertEquals(
        AcceptedList(changed),
        it.all.value
          .single()
          .acceptedList,
      )
    }
  }

  @Test
  fun saysWhoSignedOnlyTheFirstTime() {
    withProjects(findList = { list() }, findRelease = { FoundRelease(release("1.1.0")) }) {
      it.add(onDomain).join()
      val first =
        it.all.value
          .single()
          .status as ReleaseStatus.Available
      assertEquals(release("1.1.0").statement.identity.keyId, first.newSigner)
      it.onInstalled(onDomain.project, installed("1.0.0")).join()
      it.check(onDomain).join()
      assertNull(
        (
          it.all.value
            .single()
            .status as ReleaseStatus.Available
        ).newSigner,
      )
    }
  }

  @Test
  fun saysIfTheInstalledVersionWasWithdrawn() {
    val version = installed("1.0.0").version
    val withdrawn = ListedRelease(version, null, "https://example.com/1", "", isWithdrawn = true)
    withProjects(findList = { list(withdrawn) }) {
      it.add(onDomain).join()
      assertNull(
        it.all.value
          .single()
          .withdrawal,
      )
      it.onInstalled(onDomain.project, installed("1.0.0")).join()
      it.check(onDomain).join()
      assertEquals(
        withdrawn,
        it.all.value
          .single()
          .withdrawal,
      )
    }
  }

  private companion object {
    private val onDomain = ProjectReference.parse("example.com")
    private val OFFLINE = ReleaseStatus.Failed("offline")
  }
}
