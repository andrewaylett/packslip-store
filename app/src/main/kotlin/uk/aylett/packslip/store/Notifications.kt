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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import uk.aylett.packslip.ProjectName

/**
 * Tells the user about updates that need them, when they are not looking.
 *
 * Android drops these if the user has not allowed them. The app shows the same when it is opened.
 */
class Notifications(
  private val context: Context,
) {
  private val manager = context.getSystemService(NotificationManager::class.java)

  init {
    manager.createNotificationChannel(
      NotificationChannel(
        CHANNEL,
        context.getString(R.string.updates),
        NotificationManager.IMPORTANCE_DEFAULT,
      ),
    )
  }

  /** @param intent what to open, such as Android's own question about installing an update */
  fun askAbout(
    project: ProjectName,
    intent: Intent,
  ) = notify(
    project,
    context.getString(R.string.update_needs_you),
    project.value,
    intent,
  )

  /** Only for what the user can do something about, or would otherwise never hear of. */
  fun sayFailed(
    project: ProjectName,
    reason: String,
  ) = notify(
    project,
    context.getString(R.string.update_failed, project.value),
    reason,
    Intent(context, MainActivity::class.java),
  )

  /** Replaces whatever we last said about [project]. */
  private fun notify(
    project: ProjectName,
    title: String,
    text: String,
    intent: Intent,
  ) {
    val open =
      PendingIntent.getActivity(
        context,
        project.value.hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    manager.notify(
      project.value,
      ID,
      Notification
        .Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_update)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(open)
        .setAutoCancel(true)
        .build(),
    )
  }

  /** Whatever it said is out of date. */
  fun stopAskingAbout(project: ProjectName) = manager.cancel(project.value, ID)

  private companion object {
    private const val CHANNEL = "updates"
    private const val ID = 1
  }
}
