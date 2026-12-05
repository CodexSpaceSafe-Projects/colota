/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.service

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.Colota.data.DatabaseHelper
import com.Colota.data.SettingsKeys
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TrackingWatchdogWorkerTest {
    private lateinit var app: Application
    private lateinit var db: DatabaseHelper

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = DatabaseHelper.getInstance(app)
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "false")
        val config = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        TrackingWatchdogScheduler.cancel(app)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @Test
    fun `only tracking requested arms one unconstrained fifteen minute worker`() {
        TrackingWatchdogScheduler.ensurePeriodic(app)
        assertTrue(workInfos().isEmpty())

        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "true")
        TrackingWatchdogScheduler.ensurePeriodic(app)
        val first = workInfos().single()
        TrackingWatchdogScheduler.ensurePeriodic(app)
        val current = workInfos().single()

        assertEquals(first.id, current.id)
        assertEquals(WorkInfo.State.ENQUEUED, current.state)
        assertEquals(15 * 60_000L, current.periodicityInfo?.repeatIntervalMillis)
        assertEquals(Constraints.NONE, current.constraints)

        TrackingWatchdogScheduler.cancel(app)
        assertEquals(WorkInfo.State.CANCELLED, workInfos().single().state)
    }

    @Test
    fun `worker and alarm share an in flight service restart without replacing the alarm`() {
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "true")
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

        assertEquals(ListenableWorker.Result.success(), runWorker())
        assertEquals(LocationForegroundService.ACTION_RESUME_TRACKING, shadowOf(app).nextStartedService?.action)
        assertTrue(alarms.scheduledAlarms.isEmpty())

        TrackingWatchdogReceiver().onReceive(app, Intent())

        assertNull(shadowOf(app).nextStartedService)
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun `worker does not restart tracking after the user turns it off`() {
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "true")
        TrackingWatchdogScheduler.ensurePeriodic(app)
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "false")

        assertEquals(ListenableWorker.Result.success(), runWorker())

        assertNull(shadowOf(app).nextStartedService)
        assertEquals(WorkInfo.State.CANCELLED, workInfos().single().state)
    }

    @Test
    fun `worker posts the same tap to resume notification when Android blocks the start`() {
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "true")
        mockkObject(LocationForegroundService.Companion)
        try {
            every { LocationForegroundService.isStarted } returns false
            every { LocationForegroundService.isRunning } returns false
            every { LocationForegroundService.resumeTracking(any(), any()) } throws IllegalStateException("BG denied")

            assertEquals(ListenableWorker.Result.success(), runWorker())

            val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
            val notification = notifications.getNotification(NotificationHelper.STOPPED_NOTIFICATION_ID)
            assertNotNull(notification.contentIntent)
        } finally {
            unmockkObject(LocationForegroundService.Companion)
        }
    }

    private fun runWorker(): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<TrackingWatchdogWorker>(app).build().doWork()
    }

    private fun workInfos(): List<WorkInfo> = WorkManager.getInstance(app)
        .getWorkInfosForUniqueWork(TrackingWatchdogScheduler.UNIQUE_WORK).get()
}
