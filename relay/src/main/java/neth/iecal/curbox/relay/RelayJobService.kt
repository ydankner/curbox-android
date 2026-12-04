package neth.iecal.curbox.relay

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Syncs every few hours while the phone has a network, and at the times [RelaySchedule] sets. Survives reboots. */
class RelayJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            RelaySync(this).run()
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 4711
        /** The one time sync started by a [RelaySchedule] alarm. */
        const val SCHEDULED_JOB_ID = 4712
        private const val INTERVAL_MS = 3 * 60 * 60 * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, RelayJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(INTERVAL_MS)
                    .setPersisted(true)
                    .build()
            )
            RelaySchedule.scheduleNext(context)
        }
    }
}
