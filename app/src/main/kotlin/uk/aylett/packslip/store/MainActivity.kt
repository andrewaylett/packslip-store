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

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.store.ui.theme.PackslipStoreTheme

class MainActivity : ComponentActivity() {
  private val askToNotify =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) {
      // Updates carry on either way, but the user has to come here to approve any that need it.
    }

  /** A link that was opened, until the screen has taken it. */
  private var link by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val trackedProjects = (application as PackslipStoreApplication).trackedProjects
    if (savedInstanceState == null) {
      trackedProjects.checkAll()
      takeLink(intent)
    }
    setContent {
      val projects by trackedProjects.all.collectAsState()
      PackslipStoreTheme {
        TrackedProjectsScreen(
          projects,
          onAdd = trackedProjects::add,
          onRemove = trackedProjects::remove,
          onCheck = trackedProjects::check,
          onInstall = ::install,
          onRefresh = trackedProjects::checkAll,
          onSetAutomaticUpdates = trackedProjects::setAutomaticUpdates,
          link = link,
          onLinkTaken = { link = null },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    takeLink(intent)
  }

  override fun onStart() {
    super.onStart()
    isVisible = true
  }

  override fun onStop() {
    isVisible = false
    super.onStop()
  }

  /**
   * Anything can send us a link, so it only fills in the form, and the user decides. Android sends
   * it again if they come back to the app from their recent ones, which is not asking again.
   */
  private fun takeLink(intent: Intent) {
    if (intent.action != Intent.ACTION_VIEW) return
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
    link = Uri.decode(intent.dataString)
  }

  /** There is nothing to say about updates until there is something to update. */
  private fun install(reference: ProjectReference) {
    askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    (application as PackslipStoreApplication).trackedProjects.install(reference)
  }

  companion object {
    var isVisible = false
      private set
  }
}
