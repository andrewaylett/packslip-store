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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.Version

/** Hears from Android about what [ApkInstaller] gave it. */
class InstallReceiver : BroadcastReceiver() {
  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    val application = context.applicationContext as PackslipStoreApplication
    val projects = application.trackedProjects
    val project = ProjectName.parse(checkNotNull(intent.getStringExtra(EXTRA_PROJECT)))
    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
    val change =
      when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
          val question =
            checkNotNull(
              IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          // Android does not let us interrupt the user when they are doing something else.
          if (MainActivity.isVisible) {
            context.startActivity(question)
          } else {
            application.notifications.askAbout(project, question)
          }
          projects.onQuestionAsked(project)
          return
        }

        PackageInstaller.STATUS_SUCCESS -> {
          // The user may have opened the app instead of answering the notification.
          application.notifications.stopAskingAbout(project)
          projects.onInstalled(
            project,
            InstalledApp(
              checkNotNull(intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)),
              checkNotNull(Version.parse(checkNotNull(intent.getStringExtra(EXTRA_VERSION)))),
              AcceptedRelease.fromJson(checkNotNull(intent.getStringExtra(EXTRA_ACCEPTED))),
            ),
          )
        }

        PackageInstaller.STATUS_FAILURE_ABORTED -> {
          // Android also says this when it refuses an app by itself, such as when it cannot verify
          // the developer. Only the message tells them apart.
          val isCancelled = message == null || message.startsWith("INSTALL_FAILED_ABORTED")
          projects.onNotInstalled(
            project,
            if (isCancelled) context.getString(R.string.install_cancelled) else message,
          )
        }

        else -> {
          projects.onNotInstalled(project, message ?: context.getString(R.string.install_failed))
        }
      }
    // Android may stop this process as soon as we return, which could be before it is saved.
    val result = goAsync()
    change.invokeOnCompletion { result.finish() }
  }

  companion object {
    const val EXTRA_PROJECT = "uk.aylett.packslip.store.PROJECT"
    const val EXTRA_VERSION = "uk.aylett.packslip.store.VERSION"
    const val EXTRA_ACCEPTED = "uk.aylett.packslip.store.ACCEPTED"
  }
}
