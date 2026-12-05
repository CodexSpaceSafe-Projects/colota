/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.Colota.data.DatabaseHelper
import com.Colota.util.AppLogger
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import java.util.concurrent.TimeUnit

/** Low-frequency Play services updates delivered even after ordinary process death. */
object BackgroundLocationBackup {
    internal const val ACTION_UPDATE = "com.Colota.action.BACKGROUND_LOCATION_UPDATE"
    internal val INTERVAL_MS = TimeUnit.MINUTES.toMillis(15)

    private const val TAG = "BackgroundLocationBackup"
    private const val REQUEST_CODE = 9304
    private const val PREFERENCES_NAME = "background_location_backup"
    private const val REGISTERED_SESSION = "registered_session"

    private var registrationTask: Task<Void>? = null

    /** Call once tracking has been enabled and the user's choice persisted. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun register(context: Context) {
        val appContext = context.applicationContext
        try {
            val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            val previousSession = preferences.getString(REGISTERED_SESSION, null)
            val session = if (hasLocationPermission(appContext)) {
                DatabaseHelper.getInstance(appContext).getOrCreateTrackingSession()
            } else {
                null
            }
            if (previousSession != null && previousSession != session) removeRegistration(appContext, previousSession)
            if (session == null) return

            if (previousSession == session && registrationTask?.let { !it.isComplete || it.isSuccessful } == true) return

            // Persist the pending intent identity before issuing the subscription so it can
            // be cancelled even when tracking is stopped in a later process.
            if (previousSession != session && !preferences.edit().putString(REGISTERED_SESSION, session).commit()) {
                preferences.edit().remove(REGISTERED_SESSION).apply()
                AppLogger.w(TAG, "Could not persist background location backup registration")
                return
            }
            val delivery = pendingIntent(appContext, session) ?: return
            val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, INTERVAL_MS)
                .setMinUpdateIntervalMillis(INTERVAL_MS)
                .setMaxUpdateAgeMillis(0)
                .build()

            registrationTask = LocationServices.getFusedLocationProviderClient(appContext)
                .requestLocationUpdates(request, delivery)
                .addOnSuccessListener { AppLogger.d(TAG, "Background location backup registered") }
                .addOnFailureListener { failure ->
                    AppLogger.w(TAG, "Background location backup registration failed (${failure.javaClass.simpleName})")
                }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Background location backup registration failed (${e.javaClass.simpleName})")
        }
    }

    /** Cancel delivery after the user's tracking state has been disabled. */
    @Synchronized
    fun unregister(context: Context) {
        val appContext = context.applicationContext
        try {
            val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            val session = preferences.getString(REGISTERED_SESSION, null) ?: return
            if (DatabaseHelper.getInstance(appContext).getTrackingSession() != session) {
                removeRegistration(appContext, session)
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Background location backup removal failed (${e.javaClass.simpleName})")
        }
    }

    /** Remove an old subscription discovered by a broadcast after tracking was disabled or restarted. */
    @Synchronized
    internal fun discardIfObsolete(context: Context, session: String): Boolean {
        if (DatabaseHelper.getInstance(context).getTrackingSession() == session) return false
        removeRegistration(context, session)
        return true
    }

    private fun removeRegistration(context: Context, session: String) {
        pendingIntent(context, session, PendingIntent.FLAG_NO_CREATE)?.let { delivery ->
            try {
                LocationServices.getFusedLocationProviderClient(context)
                    .removeLocationUpdates(delivery)
                    .addOnFailureListener { failure ->
                        AppLogger.w(TAG, "Background location backup removal failed (${failure.javaClass.simpleName})")
                    }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Background location backup removal failed (${e.javaClass.simpleName})")
            } finally {
                // Invalidate only this token even if a fresh registration follows immediately.
                delivery.cancel()
            }
        }
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        if (preferences.getString(REGISTERED_SESSION, null) == session) {
            registrationTask = null
            preferences.edit().remove(REGISTERED_SESSION).apply()
        }
    }

    internal fun hasLocationPermission(context: Context): Boolean {
        val hasFineLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFineLocation) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    internal fun pendingIntent(context: Context, session: String, flags: Int = 0): PendingIntent? {
        val data = Uri.Builder()
            .scheme("colota")
            .authority(context.packageName)
            .appendPath("background-location")
            .appendPath(session)
            .build()
        // The URI gives each tracking session its own token and follows the result to the receiver.
        val intent = Intent(context, BackgroundLocationBackupReceiver::class.java)
            .setAction(ACTION_UPDATE)
            .setData(data)
        // Play services must be able to fill in the location result extras.
        val mutability = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags or mutability)
    }
}
