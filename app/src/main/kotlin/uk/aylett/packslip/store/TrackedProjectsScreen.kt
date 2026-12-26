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

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import uk.aylett.packslip.InvalidReferenceException
import uk.aylett.packslip.ListedRelease
import uk.aylett.packslip.ProjectReference
import uk.aylett.packslip.TrustChange
import uk.aylett.packslip.store.ui.theme.PackslipStoreTheme
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackedProjectsScreen(
  projects: List<TrackedProject>,
  onAdd: (ProjectReference) -> Unit,
  onRemove: (ProjectReference) -> Unit,
  onCheck: (ProjectReference) -> Unit,
  onInstall: (ProjectReference) -> Unit,
  onRefresh: () -> Unit,
  onSetAutomaticUpdates: (ProjectReference, Boolean) -> Unit,
  link: String? = null,
  onLinkTaken: () -> Unit = {},
) {
  Scaffold { padding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(padding)
          .consumeWindowInsets(padding)
          .imePadding()
          .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      AddProject(projects, onAdd, link, onLinkTaken)
      if (projects.isEmpty()) {
        Text(stringResource(R.string.nothing_tracked))
      } else {
        PullToRefreshBox(
          isRefreshing = projects.any { it.status == ReleaseStatus.Checking },
          onRefresh = onRefresh,
          modifier = Modifier.weight(1f),
        ) {
          // It fills the box, so that the user can pull from below a short list.
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            items(projects, key = { it.reference.toString() }) { project ->
              TrackedProjectRow(
                project,
                onRemove = { onRemove(project.reference) },
                onCheck = { onCheck(project.reference) },
                onInstall = { onInstall(project.reference) },
                onSetAutomaticUpdates = { onSetAutomaticUpdates(project.reference, it) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AddProject(
  projects: List<TrackedProject>,
  onAdd: (ProjectReference) -> Unit,
  link: String?,
  onLinkTaken: () -> Unit,
) {
  var text by rememberSaveable { mutableStateOf("") }
  var error by rememberSaveable { mutableStateOf<String?>(null) }
  var isFromLink by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(link) {
    if (link != null) {
      text = link
      isFromLink = true
      // Say now if it is wrong, rather than when the user tries to add it.
      error =
        try {
          ProjectReference.parse(link)
          null
        } catch (e: InvalidReferenceException) {
          e.message
        }
      onLinkTaken()
    }
  }

  fun submit() {
    try {
      onAdd(ProjectReference.parse(text))
      text = ""
      isFromLink = false
    } catch (e: InvalidReferenceException) {
      error = e.message
    }
  }

  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    OutlinedTextField(
      value = text,
      onValueChange = {
        text = it
        error = null
        isFromLink = false
      },
      modifier = Modifier.weight(1f),
      label = { Text(stringResource(R.string.project)) },
      supportingText = {
        Text(
          error
            ?: if (isFromLink) {
              aboutLink(ProjectReference.parse(text), projects)
            } else {
              stringResource(R.string.project_example)
            },
        )
      },
      isError = error != null,
      singleLine = true,
      keyboardOptions =
        KeyboardOptions(
          capitalization = KeyboardCapitalization.None,
          // Keyboards also capitalise names that they know, such as GitHub.
          autoCorrectEnabled = false,
          keyboardType = KeyboardType.Uri,
          imeAction = ImeAction.Done,
        ),
      keyboardActions = KeyboardActions(onDone = { submit() }),
    )
    Button(onClick = ::submit) {
      Text(stringResource(R.string.add))
    }
  }
}

/**
 * The field only has room for the start of a long name, so this repeats all of it for the user to
 * check.
 */
@Composable
private fun aboutLink(
  reference: ProjectReference,
  projects: List<TrackedProject>,
): String {
  val isTracked = projects.any { it.reference.project.isSameAs(reference.project) }
  return stringResource(
    if (isTracked) R.string.link_tracked else R.string.link_new,
    reference.toString().removePrefix("packslip:"),
  )
}

@Composable
private fun TrackedProjectRow(
  project: TrackedProject,
  onRemove: () -> Unit,
  onCheck: () -> Unit,
  onInstall: () -> Unit,
  onSetAutomaticUpdates: (Boolean) -> Unit,
) {
  val name = project.reference.toString().removePrefix("packslip:")
  Column(modifier = Modifier.fillMaxWidth()) {
    Text(name, style = MaterialTheme.typography.titleMedium)
    project.installed?.let {
      Text(stringResource(R.string.installed_version, it.version.toString()))
    }
    project.withdrawal?.let {
      Text(withdrawalText(it), color = MaterialTheme.colorScheme.error)
    }
    Status(project.status)
    AutomaticUpdates(name, project.automaticUpdates, onSetAutomaticUpdates)
    Row {
      when (val status = project.status) {
        is ReleaseStatus.Available -> {
          val label =
            if (status.changes.isEmpty()) R.string.install else R.string.install_changed
          ProjectButton(label, name, onInstall)
        }

        is ReleaseStatus.Failed, ReleaseStatus.UpToDate, ReleaseStatus.Unknown -> {
          ProjectButton(R.string.check, name, onCheck)
        }

        ReleaseStatus.Checking, is ReleaseStatus.Installing -> {}
      }
      if (!project.isOwn) {
        ProjectButton(R.string.remove, name, onRemove)
      }
    }
  }
}

@Composable
private fun withdrawalText(withdrawal: ListedRelease): String {
  val reason = withdrawal.withdrawalReason ?: return stringResource(R.string.withdrawn)
  return stringResource(R.string.withdrawn_because, reason)
}

/** The label is part of the switch, so that tapping it works too. */
@Composable
private fun AutomaticUpdates(
  project: String,
  enabled: Boolean,
  onChange: (Boolean) -> Unit,
) {
  val text = stringResource(R.string.automatic_updates)
  val description = stringResource(R.string.button_for_project, text, project)
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
        .semantics { contentDescription = description }
        .heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text)
    Switch(checked = enabled, onCheckedChange = null)
  }
}

/** Every project has the same buttons, so a screen reader has to say which one this is for. */
@Composable
private fun ProjectButton(
  @StringRes label: Int,
  project: String,
  onClick: () -> Unit,
) {
  val text = stringResource(label)
  val description = stringResource(R.string.button_for_project, text, project)
  TextButton(onClick, Modifier.semantics { contentDescription = description }) { Text(text) }
}

@Composable
private fun Status(status: ReleaseStatus) {
  when (status) {
    ReleaseStatus.Unknown -> {}

    ReleaseStatus.Checking -> {
      Text(stringResource(R.string.checking))
    }

    is ReleaseStatus.Available -> {
      Text(
        stringResource(
          R.string.available,
          status.release.statement.version
            .toString(),
        ),
      )
      if (status.isRecent) {
        Text(stringResource(R.string.recent, timeSince(status.release.signedAt)))
      }
      status.skippedRecommendation?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
      status.newSigner?.let { Text(stringResource(R.string.new_signer, it)) }
      status.changes.forEach {
        Text(stringResource(it.explanation), color = MaterialTheme.colorScheme.error)
      }
    }

    is ReleaseStatus.Installing -> {
      Text(stringResource(R.string.installing))
    }

    ReleaseStatus.UpToDate -> {
      Text(stringResource(R.string.up_to_date))
    }

    is ReleaseStatus.Failed -> {
      Text(status.reason, color = MaterialTheme.colorScheme.error)
    }
  }
}

/** Such as "3 hours ago". This device's clock may be slow, but nothing was signed in the future. */
private fun timeSince(then: Instant): String {
  val now = System.currentTimeMillis()
  return DateUtils
    .getRelativeTimeSpanString(
      minOf(then.toEpochMilli(), now),
      now,
      DateUtils.MINUTE_IN_MILLIS,
    ).toString()
}

private val TrustChange.explanation
  get() =
    when (this) {
      TrustChange.SIGNER -> R.string.signer_changed
      TrustChange.WORKFLOW_UNPINNED -> R.string.workflow_unpinned
      TrustChange.REPACKAGED -> R.string.repackaged
      TrustChange.PROVENANCE -> R.string.provenance_dropped
      TrustChange.LIST -> R.string.list_signer_changed
    }

@Preview
@Composable
private fun TrackedProjectsScreenPreview() {
  PackslipStoreTheme {
    TrackedProjectsScreen(
      projects =
        listOf(
          TrackedProject(ProjectReference.parse("owner/repo"), status = ReleaseStatus.UpToDate),
          TrackedProject(
            ProjectReference.parse("owner/other@2"),
            status = ReleaseStatus.Checking,
          ),
          TrackedProject(
            ProjectReference.parse("example.com"),
            status = ReleaseStatus.Failed("example.com does not publish a list of its releases"),
          ),
        ),
      onAdd = {},
      onRemove = {},
      onCheck = {},
      onInstall = {},
      onRefresh = {},
      onSetAutomaticUpdates = { _, _ -> },
    )
  }
}
