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

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uk.aylett.packslip.store.ui.theme.PackslipStoreTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val trackedProjects = (application as PackslipStoreApplication).trackedProjects
    if (savedInstanceState == null) trackedProjects.checkAll()
    setContent {
      val projects by trackedProjects.all.collectAsState()
      PackslipStoreTheme {
        TrackedProjectsScreen(
          projects,
          onAdd = trackedProjects::add,
          onRemove = trackedProjects::remove,
          onCheck = trackedProjects::check,
          onInstall = trackedProjects::install,
        )
      }
    }
  }
}
