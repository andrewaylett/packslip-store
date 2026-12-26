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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.TrustChange
import java.time.Duration
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class TrackedProjectsScreenTest {
  @get:Rule val compose = createComposeRule()

  private val projects = mutableStateListOf<TrackedProject>()
  private val installs = mutableListOf<ProjectReference>()
  private var refreshes = 0
  private var link by mutableStateOf<String?>(null)

  @Before
  fun showScreen() {
    compose.setContent {
      TrackedProjectsScreen(
        projects,
        onAdd = { projects += TrackedProject(it) },
        onRemove = { reference -> projects.removeAll { it.reference == reference } },
        onCheck = {},
        onInstall = { installs += it },
        onRefresh = { refreshes++ },
        onSetAutomaticUpdates = { reference, enabled ->
          val index = projects.indexOfFirst { it.reference == reference }
          projects[index] = projects[index].copy(automaticUpdates = enabled)
        },
        link = link,
        onLinkTaken = { link = null },
      )
    }
  }

  private fun add(text: String) {
    compose.onNode(hasSetTextAction()).performTextInput(text)
    compose.onNodeWithText("Add").performClick()
  }

  @Test
  fun addsAndRemovesAProject() {
    add("packslip:owner/repo@1.2")
    assertEquals(
      listOf(ProjectReference.parse("owner/repo@1.2")),
      projects.map(TrackedProject::reference),
    )
    compose.onNodeWithText("github.com/owner/repo@1.2").assertIsDisplayed()

    compose.onNodeWithText("Remove").performClick()
    compose.onNodeWithText("No apps are being tracked yet.").assertIsDisplayed()
  }

  @Test
  fun pullingDownRefreshes() {
    projects += TrackedProject(reference)
    // From below the list, which is much shorter than the screen.
    compose.onNodeWithText("Remove").performTouchInput {
      swipeDown(startY = bottom * 3, endY = bottom * 20)
    }
    compose.waitForIdle()
    assertEquals(1, refreshes)
  }

  @Test
  fun doesNotOfferToRemoveItself() {
    projects += TrackedProject(OWN_PROJECT, status = ReleaseStatus.UpToDate)
    compose.onNodeWithText("Check again").assertIsDisplayed()
    compose.onNodeWithText("Remove").assertDoesNotExist()
  }

  @Test
  fun switchesAutomaticUpdatesForOneAppOnly() {
    val other = ProjectReference.parse("owner/other")
    projects += listOf(TrackedProject(reference), TrackedProject(other))
    val switch =
      compose.onNodeWithContentDescription("Update automatically: github.com/owner/repo")
    switch.assertIsOn().performClick()
    switch.assertIsOff()
    assertEquals(
      listOf(false, true),
      projects.map(TrackedProject::automaticUpdates),
    )
    switch.performClick().assertIsOn()
  }

  @Test
  fun explainsWhatIsWrongWithAReference() {
    add("nonsense")
    compose.onNodeWithText("is not a project", substring = true).assertIsDisplayed()
    assertEquals(emptyList<TrackedProject>(), projects.toList())
  }

  @Test
  fun fillsInALinkButLeavesAddingToTheUser() {
    link = "packslip:owner/repo"
    compose
      .onNodeWithText("Tap Add to track github.com/owner/repo.", substring = true)
      .assertIsDisplayed()
    assertEquals(emptyList<TrackedProject>(), projects.toList())

    compose.onNodeWithText("Add").performClick()
    assertEquals(
      listOf(ProjectReference.parse("owner/repo")),
      projects.map(TrackedProject::reference),
    )
  }

  @Test
  fun saysThatALinkedProjectIsAlreadyTracked() {
    projects += TrackedProject(reference)
    link = "$reference@1.0.0"
    compose.onNodeWithText("You already track this project", substring = true).assertIsDisplayed()
  }

  @Test
  fun explainsWhatIsWrongWithALinkAtOnce() {
    link = "packslip:nonsense"
    compose.onNodeWithText("is not a project", substring = true).assertIsDisplayed()
  }

  @Test
  fun explainsWhatChangedBeforeInstalling() {
    projects +=
      TrackedProject(
        reference,
        installed("1.0.0"),
        ReleaseStatus.Available(release("1.1.0"), apk, null, setOf(TrustChange.SIGNER)),
      )
    compose.onNodeWithText("Version 1.1.0 is available").assertIsDisplayed()
    compose.onNodeWithText("not signed by the same workflow", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Trust and install").performClick()
    assertEquals(listOf(reference), installs)
  }

  @Test
  fun saysHowRecentAReleaseIsButStillInstallsIt() {
    val signedAt = Instant.now() - Duration.ofHours(3)
    projects +=
      TrackedProject(
        reference,
        status = ReleaseStatus.Available(release("1.1.0", signedAt), apk, null, emptySet()),
      )
    compose.onNodeWithText("released 3 hours ago", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Install").performClick()
    assertEquals(listOf(reference), installs)
  }

  @Test
  fun saysNothingAboutTheAgeOfAnOlderRelease() {
    val signedAt = Instant.now() - Duration.ofHours(25)
    projects +=
      TrackedProject(
        reference,
        status = ReleaseStatus.Available(release("1.1.0", signedAt), apk, null, emptySet()),
      )
    compose.onNodeWithText("Version 1.1.0 is available").assertIsDisplayed()
    compose.onNodeWithText("This was released", substring = true).assertDoesNotExist()
  }
}
