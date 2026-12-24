package io.github.blackwellcode.streamvault.live

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.StreamVaultApp

/**
 * Checks who is live while the app is closed. Android runs the job no more often than every 15 minutes and pushes it
 * further out while the phone is in deep sleep.
 */
class LiveCheckService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as StreamVaultApp
        running = app.appScope.launch {
            app.liveAlerts.check(background = true)
            // The next regular run catches up a failure, so never retry immediately.
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }

    companion object {
        private const val TAG = "LiveCheckService"
        private const val JOB_ID = 4720
        private const val PERIOD_MS = 15 * 60_000L

        /** Schedules or unschedules the check; an existing schedule remains untouched. */
        fun setActive(context: Context, active: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!active) return scheduler.cancel(JOB_ID)
            if (scheduler.getPendingJob(JOB_ID)?.intervalMillis == PERIOD_MS) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, LiveCheckService::class.java))
                .setPeriodic(PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.e(TAG, "Live check not scheduled")
        }
    }
}
