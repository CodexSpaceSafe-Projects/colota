/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import com.Colota.util.AppLogger
import com.google.android.gms.location.LocationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class BackgroundLocationBackupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackgroundLocationBackup.ACTION_UPDATE) return
        val session = intent.data?.lastPathSegment ?: return

        val appContext = context.applicationContext
        if (!BackgroundLocationBackup.hasLocationPermission(appContext)) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (BackgroundLocationBackup.discardIfObsolete(appContext, session)) return@launch
                val locations = LocationResult.extractResult(intent)?.locations ?: return@launch
                val nowNanos = SystemClock.elapsedRealtimeNanos()
                val freshLocations = locations.filter { isUsable(it, nowNanos) }
                if (freshLocations.isNotEmpty()) BackgroundLocationPointWriter.record(appContext, freshLocations, session)
            } catch (e: Exception) {
                AppLogger.w(TAG, "Background location backup delivery failed (${e.javaClass.simpleName})")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BackgroundLocationBackup"
        private val MAX_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(BackgroundLocationBackup.INTERVAL_MS)

        internal fun isUsable(location: Location, nowNanos: Long): Boolean {
            val fixNanos = location.elapsedRealtimeNanos
            return fixNanos > 0 && fixNanos <= nowNanos && nowNanos - fixNanos <= MAX_AGE_NANOS &&
                location.time > 0 && location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0 &&
                location.hasAccuracy() && location.accuracy.isFinite() && location.accuracy >= 0
        }
    }
}
