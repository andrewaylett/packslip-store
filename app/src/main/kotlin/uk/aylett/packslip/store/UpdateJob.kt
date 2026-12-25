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

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job
import java.util.concurrent.TimeUnit

/**
 * Updates apps, and notices new releases, several times a day. An update waits for a day after we
 * first see it, so if we looked only once a day then it could take two.
 */
class UpdateJob : JobService() {
  private var updating: Job? = null

  override fun onStartJob(params: JobParameters): Boolean {
    val projects = (application as PackslipStoreApplication).trackedProjects
    updating =
      projects.updateAll().also { job ->
        job.invokeOnCompletion { jobFinished(params, false) }
      }
    return true
  }

  /** The next time is soon enough to try again. */
  override fun onStopJob(params: JobParameters): Boolean {
    updating?.cancel()
    return false
  }

  companion object {
    private const val ID = 1

    // Each look at a project costs one of the 60 requests that GitHub allows us in an hour, or two
    // if it needs an older release. Android puts this off if we are rarely used.
    private val INTERVAL_MS = TimeUnit.HOURS.toMillis(6)

    fun schedule(context: Context) {
      val scheduler = context.getSystemService(JobScheduler::class.java)
      // Scheduling it again would start the wait again, so it might never run. But an older version
      // of the app may have left one with another interval.
      if (scheduler.getPendingJob(ID)?.intervalMillis == INTERVAL_MS) return
      scheduler.schedule(
        JobInfo
          .Builder(ID, ComponentName(context, UpdateJob::class.java))
          .setPeriodic(INTERVAL_MS)
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
          .setPersisted(true)
          .build(),
      )
    }
  }
}
