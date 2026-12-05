/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.location

import android.content.Context
import android.location.Location
import com.Colota.data.DatabaseHelper
import com.Colota.data.GeofenceHelper
import com.Colota.data.SettingsKeys
import com.Colota.service.GeofenceTransitions
import com.Colota.service.LocationForegroundService
import com.Colota.service.ServiceConfig
import com.Colota.sync.PayloadBuilder
import com.Colota.util.AppLogger
import com.Colota.util.DeviceInfoHelper
import com.Colota.util.geo.haversineDistance

/** Stores fixes delivered by the backup provider. Called on an IO thread. */
object BackgroundLocationPointWriter {
    private const val TAG = "BackgroundLocation"

    fun record(context: Context, locations: List<Location>, trackingSession: String) {
        if (locations.isEmpty()) return
        val db = DatabaseHelper.getInstance(context)
        if (db.getTrackingSession() != trackingSession) return

        val fences = GeofenceHelper(context)
        val savedZone = db.getSetting(SettingsKeys.PAUSE_ZONE_NAME)?.takeIf { it.isNotBlank() }
        if (savedZone != null) {
            val zone = fences.getGeofenceByName(savedZone) ?: return
            // The service owns holds that rely on live Wi-Fi or motion detection.
            if (zone.pauseOnWifi || zone.pauseOnMotionless) return
        }

        val config = ServiceConfig.fromDatabase(db)
        val fieldMap = PayloadBuilder.parseFieldMap(config.fieldMap).orEmpty()
        val customFields = PayloadBuilder.parseCustomFields(config.customFields).orEmpty()
        val regions = GeofenceTransitions(fences, db)
        val deviceInfo = DeviceInfoHelper(context)
        if (deviceInfo.isBatteryCritical()) return
        val (battery, batteryStatus) = deviceInfo.getBatteryStatus()
        var written = 0

        for (location in locations.sortedBy { it.elapsedRealtimeNanos }) {
            if (LocationForegroundService.isForegroundRecording(location)) continue
            if (config.filterInaccurateLocations && location.accuracy > config.accuracyThreshold) continue
            if (fences.getPauseZone(location, throwOnReadError = true) != null) continue

            val timestamp = location.time / 1000
            if (config.minUpdateDistance > 0f) {
                val previous = db.getRawMostRecentLocation(atOrBeforeTimestamp = timestamp)
                if (previous != null && haversineDistance(
                        previous.getValue("latitude") as Double, previous.getValue("longitude") as Double,
                        location.latitude, location.longitude,
                    ) < config.minUpdateDistance) continue
            }

            val payload = if (config.isOfflineMode) null else PayloadBuilder.buildLocationPayload(
                location, timestamp, battery, batteryStatus, fieldMap, customFields, config.apiFormat,
                if (config.reportsGeofences) regions.namesAt(location.latitude, location.longitude) else emptyList(),
            ).toString()
            val id = db.saveTrackingLocation(
                location, battery, batteryStatus, config.endpoint,
                queuedPayload = payload, isBackup = true, trackingSession = trackingSession,
                exitingPauseZone = savedZone,
            )
            if (id != null) written++
        }

        if (written > 0) AppLogger.i(TAG, "Backup location updates saved: $written")
    }
}
