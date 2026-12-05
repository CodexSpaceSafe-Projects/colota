/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.service

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.Colota.data.DatabaseHelper
import com.Colota.data.SettingsKeys
import com.Colota.util.AppLogger

internal object TrackingWatchdogRecovery {
    enum class Source(val tag: String) {
        ALARM("TrackingWatchdog"),
        WORK_MANAGER("TrackingWatchdogWorker")
    }

    private const val START_TIMEOUT_MS = 30_000L
    private var resumeRequestedAtMs: Long? = null

    fun isTrackingWanted(context: Context): Boolean = DatabaseHelper.getInstance(context)
        .getSetting(SettingsKeys.TRACKING_ENABLED, "false") == "true"

    @Synchronized
    fun clearPendingRestart() {
        resumeRequestedAtMs = null
    }

    /** Returns false when a transient error warrants another check. */
    @Synchronized
    fun check(context: Context, source: Source): Boolean {
        try {
            if (!isTrackingWanted(context)) {
                AppLogger.d(source.tag, "Tracking not wanted - watchdog disarmed")
                if (source == Source.WORK_MANAGER) TrackingWatchdogScheduler.cancelPeriodicIfTrackingOff(context)
                return true
            }

            if (LocationForegroundService.isStarted) {
                AppLogger.d(source.tag, "Service is running")
                rearmAlarm(context, source)
                return true
            }

            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                val disposition = if (source == Source.ALARM) "watchdog disarmed" else "restart skipped"
                AppLogger.w(source.tag, "Service is down but location permission is missing - $disposition")
                return true
            }

            // Keep the next alarm queued even if starting or notifying fails.
            rearmAlarm(context, source)
            val now = SystemClock.elapsedRealtime()
            val pendingSince = resumeRequestedAtMs
            if (pendingSince != null && now - pendingSince < START_TIMEOUT_MS) {
                AppLogger.d(source.tag, "Tracking restart already requested")
                return true
            }

            if (LocationForegroundService.isRunning) {
                AppLogger.w(source.tag, "Service was created but never started - starting it")
            } else {
                AppLogger.w(source.tag, "Tracking wanted but the service is not running - restarting")
            }
            try {
                LocationForegroundService.resumeTracking(context, "Restarted by watchdog")
                // startForegroundService returns before onStartCommand can mark it started.
                resumeRequestedAtMs = now
            } catch (e: Exception) {
                AppLogger.e(source.tag, "Watchdog restart failed (${e.javaClass.simpleName})", e)
                notifyStartBlocked(context, source.tag)
            }
            return true
        } catch (e: Exception) {
            // A tick can land mid-restore, when the database is temporarily unavailable.
            AppLogger.e(source.tag, "Watchdog tick failed", e)
            rearmAlarm(context, source)
            return false
        }
    }

    @Synchronized
    fun notifyStartBlocked(context: Context, tag: String = Source.ALARM.tag) {
        try {
            if (!isTrackingWanted(context)) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = manager.getNotificationChannel(NotificationHelper.STOPPED_CHANNEL_ID)
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
                channel?.importance == NotificationManager.IMPORTANCE_NONE
            ) {
                AppLogger.w(tag, "Cannot prompt to resume either - notifications are denied")
                return
            }

            val helper = NotificationHelper(context, manager)
            helper.createChannel()
            manager.notify(
                NotificationHelper.STOPPED_NOTIFICATION_ID,
                helper.buildStoppedNotification(NotificationHelper.StopReason.KILLED, unexpected = true)
            )
        } catch (e: Exception) {
            AppLogger.e(tag, "Could not prompt to resume tracking", e)
        }
    }

    private fun rearmAlarm(context: Context, source: Source) {
        if (source == Source.ALARM) TrackingWatchdogScheduler.schedule(context)
    }
}
