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

/** Updates apps once a day. */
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

  /** The next day is soon enough to try again. */
  override fun onStopJob(params: JobParameters): Boolean {
    updating?.cancel()
    return false
  }

  companion object {
    private const val ID = 1

    fun schedule(context: Context) {
      val scheduler = context.getSystemService(JobScheduler::class.java)
      // Scheduling it again would start the day again, so it might never run.
      if (scheduler.getPendingJob(ID) != null) return
      scheduler.schedule(
        JobInfo
          .Builder(ID, ComponentName(context, UpdateJob::class.java))
          .setPeriodic(TimeUnit.DAYS.toMillis(1))
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
          .setPersisted(true)
          .build(),
      )
    }
  }
}
