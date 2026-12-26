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

import android.app.Activity
import android.app.ActivityOptions
import android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import uk.aylett.packslip.AcceptedRelease
import uk.aylett.packslip.FoundRelease
import uk.aylett.packslip.VerifiedRelease
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/** Has Android really install things, and answers its questions as a user would. */
@RunWith(AndroidJUnit4::class)
class InstallTest {
  @get:Rule val folder = TemporaryFolder()

  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context: Context = instrumentation.targetContext
  private val application = context.applicationContext as PackslipStoreApplication
  private val notificationManager = context.getSystemService(NotificationManager::class.java)
  private val scope = CoroutineScope(Job() + Dispatchers.Main)

  private lateinit var original: TrackedProjects
  private lateinit var projects: TrackedProjects

  /** What the project offers, with the APK that it says it is. */
  private lateinit var offered: VerifiedRelease
  private var offeredApk = ByteArray(0)
  private var now = Instant.now()

  @Before
  fun replaceProjects() {
    shell("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
    shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
    shell("pm uninstall $PLAIN")
    notificationManager.cancelAll()
    original = application.trackedProjects
    val installer = ApkInstaller(context) { _, _ -> offeredApk.inputStream() }
    projects =
      TrackedProjects(
        store = TrackedProjectStore(folder.root.resolve("projects")),
        scope = scope,
        installApk = installer::install,
        // Some tests pretend to have installed an app. For the rest, we have to ask Android.
        isPresent = { it == installed("1.0.0").packageName || application.isPresent(it) },
        onApprovalNeeded = {},
        onUpdateFailed = application.notifications::sayFailed,
        correctCase = { it },
        findList = { _, _ -> null },
        findRelease = { _, _, _, _ -> FoundRelease(offered) },
        findAmong = { _, _, _, _, _ -> null },
        now = { now },
      )
    application.trackedProjects = projects
  }

  @After
  fun restoreProjects() {
    application.trackedProjects = original
    context.packageManager.packageInstaller.run {
      mySessions.forEach {
        try {
          abandonSession(it.sessionId)
        } catch (_: SecurityException) {
          // It finished by itself.
        }
      }
    }
    notificationManager.cancelAll()
    shell("pm uninstall $PLAIN")
  }

  private fun shell(command: String): String =
    ParcelFileDescriptor
      .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
      .use { it.readBytes().decodeToString() }

  private fun offer(
    version: String,
    fixture: String = "plain",
    size: Long? = null,
  ) {
    offeredApk =
      instrumentation.context.assets
        .open("fixture-$fixture-debug.apk")
        .use { it.readBytes() }
    val digest =
      MessageDigest
        .getInstance("SHA-256")
        .digest(offeredApk)
        .joinToString("") { "%02x".format(it) }
    offered =
      release(version).let {
        it.copy(
          statement =
            it.statement.copy(
              artifacts = listOf(apk.copy(size = size ?: offeredApk.size.toLong())),
              digests = mapOf(apk.name to digest),
            ),
        )
      }
  }

  private suspend fun install() {
    projects.add(reference).join()
    assertTrue(project().toString(), project().status is ReleaseStatus.Available)
    projects.install(reference).join()
  }

  private fun project() = projects.all.value.single()

  private suspend fun waitUntil(isDone: (TrackedProject) -> Boolean): TrackedProject =
    try {
      withTimeout(TIMEOUT_MS) { projects.all.first { isDone(it.single()) }.single() }
    } catch (e: TimeoutCancellationException) {
      throw AssertionError("Still ${project()}, with ${screen().map { it.text }} on screen", e)
    }

  private suspend fun waitForFailure() =
    (waitUntil { it.status is ReleaseStatus.Failed }.status as ReleaseStatus.Failed).reason

  private suspend fun waitForInstall(version: String) {
    val project = waitUntil { it.status == ReleaseStatus.UpToDate }
    assertEquals(
      InstalledApp(PLAIN, offered.statement.version, AcceptedRelease(offered)),
      project.installed,
    )
    assertEquals(version, project.installed?.version.toString())
  }

  private fun waitForNotification(): Notification {
    waitFor("a notification") { notificationManager.activeNotifications.isNotEmpty() }
    return notificationManager.activeNotifications.single().notification
  }

  private fun waitFor(
    what: String,
    isDone: () -> Boolean,
  ) {
    val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
    while (!isDone()) {
      if (SystemClock.uptimeMillis() > deadline) {
        throw AssertionError("No $what, with ${screen().map { it.text }} on screen")
      }
      SystemClock.sleep(200)
    }
  }

  private fun screen(): List<AccessibilityNodeInfo> {
    fun below(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
      if (node == null) {
        emptyList()
      } else {
        listOf(node) + (0 until node.childCount).flatMap { below(node.getChild(it)) }
      }
    return below(instrumentation.uiAutomation.rootInActiveWindow)
  }

  /** Answers Android's question, whose words depend on its version. */
  private fun answer(vararg answers: String) =
    waitFor("button for ${answers.toList()}") {
      screen()
        // Our own screen also has a button to install things.
        .filter { it.packageName != context.packageName && it.isClickable && it.isEnabled }
        .firstOrNull { button -> answers.any { it.equals(button.text?.toString(), true) } }
        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

  /** Opens the app as a launcher does, which Android can tell from other ways of opening it. */
  private fun withAppOpen(block: suspend (Activity) -> Unit) {
    val activity =
      instrumentation.startActivitySync(
        checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)),
      )
    try {
      runBlocking { block(activity) }
    } finally {
      instrumentation.runOnMainSync(activity::finish)
      waitFor("end to the app") { !MainActivity.isVisible }
    }
  }

  @Test
  fun installsAndThenUpdatesWithoutAsking() {
    offer("1.0.0")
    withAppOpen {
      install()
      answer("Install")
      waitForInstall("1.0.0")
      // Looking again must not offer what has just been installed.
      projects.check(reference).join()
      assertEquals(ReleaseStatus.UpToDate, project().status)
    }
    offer("1.1.0")
    runBlocking {
      projects.updateAll().join()
      assertEquals("1.0.0", project().installed?.version.toString())
      now += Duration.ofDays(1)
      projects.updateAll().join()
      waitUntil { it.installed?.version.toString() == "1.1.0" }
      waitForInstall("1.1.0")
    }
    assertEquals(0, notificationManager.activeNotifications.size)
  }

  @Test
  fun saysWhenTheUserCancels() {
    offer("1.0.0")
    withAppOpen {
      install()
      answer("Cancel")
      assertEquals(context.getString(R.string.install_cancelled), waitForFailure())
      assertNull(project().installed)
    }
  }

  @Test
  fun notifiesAnUnseenUserOfAQuestion() =
    runBlocking {
      offer("1.0.0")
      install()
      val notification = waitForNotification()
      assertEquals(
        reference.project.value,
        notification.extras.getString(Notification.EXTRA_TEXT),
      )
      // Nothing obliges the user to answer, so they can also start again.
      waitUntil { it.status is ReleaseStatus.Available }
      // Unlike Android's own notifications, we have to say that this may open something.
      notification.contentIntent.send(
        ActivityOptions
          .makeBasic()
          .setPendingIntentBackgroundActivityStartMode(MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
          .toBundle(),
      )
      answer("Install")
      waitForInstall("1.0.0")
    }

  @Test
  fun stopsAskingOnceInstalled() {
    offer("1.0.0")
    runBlocking {
      install()
      waitForNotification()
    }
    withAppOpen {
      waitUntil { it.status is ReleaseStatus.Available }
      projects.install(reference).join()
      answer("Install")
      waitForInstall("1.0.0")
    }
    waitFor("end to the notification") { notificationManager.activeNotifications.isEmpty() }
  }

  @Test
  fun refusesToSwapOneAppForAnother() =
    runBlocking {
      offer("1.1.0")
      projects.add(reference).join()
      // This was a different package.
      projects.onInstalled(reference.project, installed("1.0.0")).join()
      install()
      val reason = waitForFailure()
      assertTrue(reason, reason.startsWith("INSTALL_FAILED_INVALID_APK"))
      assertEquals(installed("1.0.0"), project().installed)
      assertEquals("", shell("pm list packages $PLAIN"))
    }

  @Test
  fun notifiesTheUserOfAnUpdateThatCannotWork() =
    runBlocking {
      offer("1.1.0")
      projects.add(reference).join()
      // This was a different package.
      projects.onInstalled(reference.project, installed("1.0.0")).join()
      projects.updateAll().join()
      now += Duration.ofDays(1)
      projects.updateAll().join()
      val extras = waitForNotification().extras
      assertEquals(
        context.getString(R.string.update_failed, reference.project.value),
        extras.getString(Notification.EXTRA_TITLE),
      )
      assertEquals(waitForFailure(), extras.getString(Notification.EXTRA_TEXT))
    }

  @Test
  fun saysWhenAnAppIsSignedBySomebodyElse() {
    offer("1.0.0", "conflicting")
    withAppOpen {
      install()
      answer("Install", "Update")
      val reason = waitForFailure()
      assertTrue(reason, reason.startsWith("INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
      assertNull(project().installed)
    }
  }

  @Test
  fun saysWhenThereIsNoRoom() =
    runBlocking {
      offer("1.0.0", size = 1L shl 50)
      install()
      val reason = waitForFailure()
      assertTrue(reason, Regex("space|storage").containsMatchIn(reason))
      assertTrue((project().status as ReleaseStatus.Failed).isLasting)
      assertNull(project().installed)
    }

  /** Android calls this aborted too. We cannot make it happen, so this says what Android would. */
  @Test
  fun doesNotBlameTheUserForWhatAndroidRefuses() =
    runBlocking {
      offer("1.0.0")
      projects.add(reference).join()
      val message = "INSTALL_FAILED_VERIFICATION_FAILURE: the developer is not verified"
      context.sendBroadcast(refusal(message))
      assertEquals(message, waitForFailure())
    }

  @Test
  fun doesNotNotifyTheUserOfWhatMayPass() =
    runBlocking {
      offer("1.0.0")
      projects.add(reference).join()
      context.sendBroadcast(
        refusal("INSTALL_FAILED_VERIFICATION_FAILURE: offline")
          .putExtra(InstallReceiver.EXTRA_AUTOMATIC, true)
          .putExtra(
            PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON,
            PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_NETWORK_UNAVAILABLE,
          ),
      )
      context.sendBroadcast(
        refusal("INSTALL_FAILED_VERIFICATION_TIMEOUT")
          .putExtra(InstallReceiver.EXTRA_AUTOMATIC, true),
      )
      // The user asked for this one, so is looking.
      context.sendBroadcast(refusal("INSTALL_FAILED_VERIFICATION_FAILURE: manual"))
      val lasting = "INSTALL_FAILED_VERIFICATION_FAILURE: blocked"
      context.sendBroadcast(refusal(lasting).putExtra(InstallReceiver.EXTRA_AUTOMATIC, true))
      // We only say the first thing about each version, so this shows that we ignored the others.
      val notification = waitForNotification()
      assertEquals(lasting, notification.extras.getString(Notification.EXTRA_TEXT))
    }

  private fun refusal(message: String) =
    Intent(context, InstallReceiver::class.java)
      .putExtra(InstallReceiver.EXTRA_PROJECT, reference.project.value)
      .putExtra(InstallReceiver.EXTRA_VERSION, "1.0.0")
      .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
      .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, message)

  @Test
  fun opensTheSameScreenFromANotification() =
    withAppOpen { opened ->
      // This also hears when Android goes back to a screen that is already there.
      val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
      try {
        application.notifications.askAbout(
          reference.project,
          Intent(context, MainActivity::class.java),
        )
        waitForNotification().contentIntent.send()
        assertSame(opened, instrumentation.waitForMonitorWithTimeout(monitor, 5_000))
        assertTrue(MainActivity.isVisible)
      } finally {
        instrumentation.removeMonitor(monitor)
      }
    }

  private companion object {
    private const val PLAIN = "uk.aylett.packslip.fixture"
    private const val TIMEOUT_MS = 60_000L
  }
}
