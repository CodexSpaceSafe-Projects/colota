package com.Colota.location

import android.content.Context
import android.database.sqlite.SQLiteException
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import com.Colota.data.DatabaseHelper
import com.Colota.data.GeofenceHelper
import com.Colota.data.SettingsKeys
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class BackgroundLocationPointWriterTest {
    private lateinit var context: Context
    private lateinit var db: DatabaseHelper
    private lateinit var session: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = DatabaseHelper.getInstance(context)
        db.saveSetting(SettingsKeys.TRACKING_ENABLED, "true")
        session = requireNotNull(db.getTrackingSession())
    }

    @After
    fun tearDown() {
        db.close()
        DatabaseHelper::class.java.getDeclaredField("INSTANCE").apply {
            isAccessible = true
            set(null, null)
        }
    }

    @Test
    fun `backup honors pause zones and active holds, and keeps offline fixes local`() {
        GeofenceHelper(context).insertGeofence("Home", 52.0, 13.0, 100.0, pauseTracking = true)
        db.saveSetting("isOfflineMode", "true")
        db.saveSetting(SettingsKeys.PAUSE_ZONE_NAME, "Home")
        db.saveSetting(SettingsKeys.PAUSE_ZONE_WIFI_ACTIVE, "true")
        val indoors = fix(52.0, 1_000L)
        val outdoors = fix(52.02, 1_060L)

        BackgroundLocationPointWriter.record(context, listOf(indoors, outdoors), session)
        assertTrue(points().isEmpty())

        db.saveSetting(SettingsKeys.PAUSE_ZONE_WIFI_ACTIVE, "false")
        BackgroundLocationPointWriter.record(context, listOf(indoors, outdoors), session)
        assertEquals(listOf(1_060L), points().map { it["timestamp"] })
        assertEquals("Home", db.getSetting(SettingsKeys.PAUSE_ZONE_NAME))
        assertTrue(db.getQueuedLocations().isEmpty())
    }

    @Test
    fun `backup uses the earlier history to filter batched fixes and queues accepted points`() {
        db.saveSetting("minUpdateDistance", "100")
        db.saveSetting("filterInaccurateLocations", "true")
        db.saveSetting("accuracyThreshold", "50")
        db.saveSetting("fieldMap", """{"lat":"latitude"}""")
        db.saveLocation(latitude = 52.0, longitude = 13.0, timestamp = 1_000L)
        db.saveLocation(latitude = 53.0, longitude = 13.0, timestamp = 1_900L)

        val overlapping = fix(52.00001, 1_060L)
        val inaccurate = fix(52.02, 1_120L).apply { accuracy = 100f }
        val accepted = fix(52.02, 1_180L)
        BackgroundLocationPointWriter.record(context, listOf(accepted, inaccurate, overlapping), session)

        assertEquals(listOf(1_900L, 1_180L, 1_000L), points().map { it["timestamp"] })
        val payload = JSONObject(db.getQueuedLocations().single().payload)
        assertEquals(52.02, payload.getDouble("latitude"), 0.0)
        assertEquals(1_180L, payload.getLong("tst"))
    }

    @Test
    fun `backup skips writing when pause-zone definitions cannot be read`() {
        assertTrue(GeofenceHelper(context).getEnabledRegions().orEmpty().isEmpty())
        db.writableDatabase.execSQL("DROP TABLE geofences")
        assertThrows(SQLiteException::class.java) {
            BackgroundLocationPointWriter.record(context, listOf(fix(52.02, 1_180L)), session)
        }
        assertTrue(points().isEmpty())
    }

    private fun points() = db.getTableData(DatabaseHelper.TABLE_LOCATIONS, 10, 0)

    private fun fix(latitude: Double, seconds: Long) = Location("fused").apply {
        this.latitude = latitude
        longitude = 13.0
        accuracy = 10f
        time = TimeUnit.SECONDS.toMillis(seconds)
        elapsedRealtimeNanos = TimeUnit.SECONDS.toNanos(seconds)
    }
}
