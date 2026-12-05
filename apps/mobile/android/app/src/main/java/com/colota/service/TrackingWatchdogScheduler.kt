/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.service

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.Colota.util.AlarmScheduler
import com.Colota.util.AppLogger
import java.util.concurrent.TimeUnit

/**
 * Restarts tracking the system killed while the app was closed. Distinct from the in-service
 * pause watchdog, which lives on the GPS stream and dies with the service it would have to watch.
 *
 * An allow-while-idle alarm rearms itself on each tick. A separate persistent WorkManager
 * request gives the system another opportunity to run the check if the alarm is delayed.
 */
object TrackingWatchdogScheduler {

    private const val TAG = "TrackingWatchdog"
    internal const val UNIQUE_WORK = "tracking-watchdog"

    /** Above the ~9min Doze floor for allow-while-idle, and matches the default heartbeat. */
    const val INTERVAL_MS = 15 * 60_000L

    /** Nothing wakes the app when Location comes back on; Doze still batches this to ~9 min. */
    const val LOCATION_OFF_RETRY_MS = 5 * 60_000L

    private val alarm = AlarmScheduler(
        tag = TAG,
        requestCode = 9303,
        receiver = TrackingWatchdogReceiver::class.java
    )

    fun schedule(context: Context) = alarm.schedule(context, INTERVAL_MS)

    fun scheduleRecovery(context: Context) = alarm.schedule(context, 60_000L)

    fun scheduleLocationOffRetry(context: Context) = alarm.schedule(context, LOCATION_OFF_RETRY_MS)

    @Synchronized
    fun ensurePeriodic(context: Context) {
        try {
            if (!TrackingWatchdogRecovery.isTrackingWanted(context)) return
            val request = PeriodicWorkRequestBuilder<TrackingWatchdogWorker>(
                INTERVAL_MS, TimeUnit.MILLISECONDS
            ).setInitialDelay(INTERVAL_MS, TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: Exception) {
            AppLogger.e(TAG, "Could not schedule periodic watchdog", e)
        }
    }

    @Synchronized
    internal fun cancelPeriodicIfTrackingOff(context: Context) {
        if (!TrackingWatchdogRecovery.isTrackingWanted(context)) cancelPeriodic(context)
    }

    fun clearPendingRestart() = TrackingWatchdogRecovery.clearPendingRestart()

    fun cancel(context: Context) {
        clearPendingRestart()
        alarm.cancel(context)
        cancelPeriodic(context)
    }

    @Synchronized
    private fun cancelPeriodic(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK)
        } catch (e: Exception) {
            AppLogger.e(TAG, "Could not cancel periodic watchdog", e)
        }
    }
}
