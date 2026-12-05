/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.location

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class BackgroundLocationBackupTest {
    private val nowNanos = TimeUnit.MINUTES.toNanos(90)

    @Test
    fun `requires fine and background location permission`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertFalse(BackgroundLocationBackup.hasLocationPermission(app))

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(BackgroundLocationBackup.hasLocationPermission(app))

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        assertTrue(BackgroundLocationBackup.hasLocationPermission(app))
    }

    @Test
    @Config(sdk = [28])
    fun `requires fine location on Android versions without separate background permission`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(BackgroundLocationBackup.hasLocationPermission(app))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(BackgroundLocationBackup.hasLocationPermission(app))
    }

    @Test
    fun `backup receiver is declared and non exported`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val component = ComponentName(app, BackgroundLocationBackupReceiver::class.java)
        val receiver = app.packageManager.getReceiverInfo(component, 0)
        assertFalse(receiver.exported)
    }

    @Test
    fun `each tracking session has its own explicit mutable delivery token`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val first = requireNotNull(BackgroundLocationBackup.pendingIntent(app, "first"))
        val second = requireNotNull(BackgroundLocationBackup.pendingIntent(app, "second"))

        assertNotEquals(first, second)
        assertEquals(first, BackgroundLocationBackup.pendingIntent(app, "first", PendingIntent.FLAG_NO_CREATE))
        assertFalse(first.isImmutable)
        assertEquals(ComponentName(app, BackgroundLocationBackupReceiver::class.java), shadowOf(first).savedIntent.component)
        assertEquals("first", shadowOf(first).savedIntent.data?.lastPathSegment)
    }

    @Test
    fun `rejects expired and future fixes using the elapsed clock`() {
        assertTrue(BackgroundLocationBackupReceiver.isUsable(location(nowNanos), nowNanos))
        assertFalse(BackgroundLocationBackupReceiver.isUsable(location(nowNanos + 1), nowNanos))
        val maxAgeNanos = TimeUnit.MILLISECONDS.toNanos(BackgroundLocationBackup.INTERVAL_MS)
        assertFalse(BackgroundLocationBackupReceiver.isUsable(location(nowNanos - maxAgeNanos - 1), nowNanos))
    }

    @Test
    fun `rejects fixes with no accuracy or invalid coordinates`() {
        assertFalse(BackgroundLocationBackupReceiver.isUsable(location(nowNanos).also { it.removeAccuracy() }, nowNanos))
        assertFalse(BackgroundLocationBackupReceiver.isUsable(location(nowNanos).also { it.longitude = 181.0 }, nowNanos))
    }

    private fun location(fixNanos: Long) = Location("fused").apply {
        latitude = 20.0
        longitude = 40.0
        accuracy = 15f
        elapsedRealtimeNanos = fixNanos
        time = 1_700_000_000_000
    }
}
