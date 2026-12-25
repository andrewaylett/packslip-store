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

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.Artifact
import uk.aylett.packslip.Fetcher
import uk.aylett.packslip.ProjectName
import uk.aylett.packslip.VerifiedRelease
import uk.aylett.packslip.download
import java.io.IOException

/** An APK that is ready to be downloaded and installed. */
data class InstallRequest(
  val project: ProjectName,
  val release: VerifiedRelease,
  val apk: Artifact,
  /** The app that this must be an update of, or null if we have not installed it before. */
  val packageName: String?,
  /** Whether the user did not ask for this, so might have to be told if it fails. */
  val isAutomatic: Boolean = false,
)

/** Android would not start to install something. */
class InstallException(
  message: String,
  cause: Throwable,
) : Exception(message, cause)

/** Hands APKs to Android, which tells [InstallReceiver] how it went. */
class ApkInstaller(
  private val context: Context,
  private val fetcher: Fetcher,
) {
  /**
   * Returns once Android has the whole APK, which is before it has installed it.
   *
   * @throws uk.aylett.packslip.VerificationException if the download is not the expected APK
   * @throws InstallException if there is no room for it
   * @throws java.io.IOException if we could not download it
   */
  fun install(request: InstallRequest) {
    val installer = context.packageManager.packageInstaller
    val params =
      SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
        setSize(request.apk.size)
        // Android decides whether we may have this. If not, it asks the user after all.
        setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
        // Otherwise a project could install something else in place of an update.
        request.packageName?.let(::setAppPackageName)
      }
    val id =
      try {
        installer.createSession(params)
      } catch (e: IOException) {
        // Android says that this is for a lack of space. It must not look like a bad connection.
        throw InstallException(e.message ?: e.toString(), e)
      }
    try {
      installer.openSession(id).use { session ->
        session.openWrite("base.apk", 0, request.apk.size).use { output ->
          request.release.download(request.apk, fetcher, output)
          session.fsync(output)
        }
        session.commit(resultOf(id, request).intentSender)
      }
    } catch (e: Throwable) {
      installer.abandonQuietly(id)
      throw e
    }
  }

  private fun PackageInstaller.abandonQuietly(id: Int) =
    try {
      abandonSession(id)
    } catch (_: SecurityException) {
      // It has already gone.
    }

  /** Carries all that we need to remember, as this process may not last until the answer comes. */
  private fun resultOf(
    id: Int,
    request: InstallRequest,
  ): PendingIntent {
    val intent =
      Intent(context, InstallReceiver::class.java)
        .putExtra(InstallReceiver.EXTRA_PROJECT, request.project.value)
        .putExtra(
          InstallReceiver.EXTRA_VERSION,
          request.release.statement.version
            .toString(),
        ).putExtra(InstallReceiver.EXTRA_ACCEPTED, AcceptedRelease(request.release).toJson())
        .putExtra(InstallReceiver.EXTRA_AUTOMATIC, request.isAutomatic)
    // It has to be mutable for Android to add the result to it.
    return PendingIntent.getBroadcast(
      context,
      id,
      intent,
      PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
  }
}
