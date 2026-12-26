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

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.bouncycastle.jce.provider.BouncyCastleProvider
import uk.aylett.packslip.BundleVerifier
import uk.aylett.packslip.HttpFetcher
import uk.aylett.packslip.ReleaseFinder
import uk.aylett.packslip.SigstoreKeys
import uk.aylett.packslip.Version
import java.io.File
import java.security.Security

class PackslipStoreApplication : Application() {
  /** Only the tests replace this. */
  lateinit var trackedProjects: TrackedProjects
    internal set
  lateinit var notifications: Notifications
    private set

  override fun onCreate() {
    super.onCreate()
    replaceBouncyCastle()
    notifications = Notifications(this)
    val fetcher = HttpFetcher()
    // Reading Sigstore's keys is slow, so wait until we need them.
    val finder by lazy {
      val keys =
        SigstoreKeys(File(filesDir, "sigstore-keys")) {
          Log.w("SigstoreKeys", "Could not refresh Sigstore's keys", it)
        }
      ReleaseFinder(fetcher, BundleVerifier(keys))
    }
    trackedProjects =
      TrackedProjects(
        store = TrackedProjectStore(File(filesDir, "tracked-projects")),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        installApk = ApkInstaller(this, fetcher)::install,
        isPresent = ::isPresent,
        onApprovalNeeded = { notifications.askAbout(it, Intent(this, MainActivity::class.java)) },
        onUpdateFailed = notifications::sayFailed,
        correctCase = { finder.correctCase(it) },
        findList = { project, accepted -> finder.findList(project, accepted) },
        findRelease = {
          reference,
          accepted,
          list,
          isUsable,
          ->
          finder.find(reference, accepted, list, isUsable)
        },
        findAmong = {
          versions,
          reference,
          accepted,
          list,
          isUsable,
          ->
          finder.findAmong(versions, reference, accepted, list, isUsable)
        },
        ownApp = ownApp(),
      )
    UpdateJob.schedule(this)
  }

  private fun ownApp() =
    OwnApp(
      packageName,
      packageManager.getPackageInfo(packageName, 0).versionName?.let(Version::parse),
    )

  /** This needs permission to see other apps, even the ones that we installed. */
  internal fun isPresent(packageName: String) =
    try {
      packageManager.getPackageInfo(packageName, 0)
      true
    } catch (_: PackageManager.NameNotFoundException) {
      false
    }

  /**
   * Android has a Bouncy Castle of its own with most of the algorithms taken out. Sigstore asks for
   * the provider by name, so would get that one. Android's preferred provider still comes first.
   */
  private fun replaceBouncyCastle() {
    Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
    Security.addProvider(BouncyCastleProvider())
  }
}
