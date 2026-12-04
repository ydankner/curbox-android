package neth.iecal.curbox.relay

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Syncs at fixed times around the daily review, on top of the periodic sync. The review runs at
 * 05:00 UTC and pushes a few minutes later, so the relay sends yesterday's digest before it and
 * fetches the suggestions soon after, with one later try. Times are in UTC like the review's
 * schedule, so daylight saving moves both together.
 */
object RelaySchedule {
    /** Minutes after midnight UTC. */
    val TIMES_UTC_MINUTES = listOf(4 * 60 + 40, 5 * 60 + 25, 6 * 60 + 15)

    private const val ACTION_SYNC = "neth.iecal.curbox.relay.SCHEDULED_SYNC"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** The first sync time strictly after [nowMs]. */
    fun nextTimeMs(nowMs: Long): Long {
        val dayStart = nowMs - Math.floorMod(nowMs, DAY_MS)
        for (dayOffset in 0..1) {
            for (minutes in TIMES_UTC_MINUTES) {
                val time = dayStart + dayOffset * DAY_MS + minutes * 60_000L
                if (time > nowMs) return time
            }
        }
        error("unreachable")
    }

    /** Sets the alarm for the next sync time, replacing any earlier one. */
    fun scheduleNext(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val atMs = nextTimeMs(System.currentTimeMillis())
        // An inexact alarm may come up to an hour late, which would miss the review's results.
        val canBeExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        if (canBeExact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, alarmIntent(context))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, alarmIntent(context))
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, Receiver::class.java).setAction(ACTION_SYNC),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** A one time sync as soon as there is a network. Expedited where possible, so Doze does not hold it. */
    private fun syncSoon(context: Context) {
        val builder = JobInfo.Builder(RelayJobService.SCHEDULED_JOB_ID, ComponentName(context, RelayJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setExpedited(true)
        else builder.setOverrideDeadline(10 * 60_000L)
        context.getSystemService(JobScheduler::class.java).schedule(builder.build())
    }

    /** Runs the scheduled sync, and sets the alarms again after a reboot or an update. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!RelayConfig(context).isComplete) return
            if (intent.action == ACTION_SYNC) syncSoon(context)
            scheduleNext(context)
        }
    }
}
