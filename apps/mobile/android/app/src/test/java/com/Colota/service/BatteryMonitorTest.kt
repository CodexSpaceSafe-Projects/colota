package com.Colota.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.Colota.util.AppLogger
import com.Colota.util.BatteryStatus
import com.Colota.util.DeviceInfoHelper
import io.mockk.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * BatteryMonitor fires the critical callback from the ACTION_BATTERY_CHANGED broadcast
 * (not the GPS stream), and register/unregister are idempotent.
 */
class BatteryMonitorTest {

    private lateinit var context: Context
    private lateinit var deviceInfoHelper: DeviceInfoHelper
    private var criticalCount = 0
    private lateinit var monitor: BatteryMonitor

    @Before
    fun setUp() {
        context = mockk(relaxed = true)
        deviceInfoHelper = DeviceInfoHelper(context)
        criticalCount = 0
        monitor = BatteryMonitor(context, deviceInfoHelper) { criticalCount++ }

        mockkStatic(ContextCompat::class)
        every { ContextCompat.registerReceiver(context, any(), any(), ContextCompat.RECEIVER_NOT_EXPORTED) } returns null
        mockkObject(AppLogger)
        every { AppLogger.d(any(), any()) } just Runs
        every { AppLogger.w(any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkObject(AppLogger)
        unmockkStatic(ContextCompat::class)
    }

    private fun fireBatteryBroadcast(intent: Intent?) {
        val field = BatteryMonitor::class.java.getDeclaredField("receiver").apply { isAccessible = true }
        val receiver = field.get(monitor) as BroadcastReceiver
        receiver.onReceive(context, intent)
    }

    @Test
    fun `checks a critical battery and updates the report from the broadcast alone`() {
        monitor.start()
        fireBatteryBroadcast(batteryIntent(level = 4))

        assertEquals(1, criticalCount)
        assertEquals(4 to BatteryStatus.DISCHARGING, deviceInfoHelper.getCachedBatteryStatus())
        verify(exactly = 0) { context.registerReceiver(null, any()) }
    }

    @Test
    fun `battery at the threshold and a plugged low battery both keep tracking`() {
        monitor.start()
        fireBatteryBroadcast(batteryIntent(level = 5))
        fireBatteryBroadcast(batteryIntent(
            level = 4, plugged = BatteryManager.BATTERY_PLUGGED_USB,
            status = BatteryManager.BATTERY_STATUS_NOT_CHARGING,
        ))

        assertEquals(0, criticalCount)
        assertEquals(4 to BatteryStatus.DISCHARGING, deviceInfoHelper.getCachedBatteryStatus())
        verify(exactly = 0) { context.registerReceiver(null, any()) }
    }

    @Test
    fun `missing or incomplete battery broadcasts fall back to the sticky state`() {
        monitor.start()
        every { context.registerReceiver(null, any()) } returns batteryIntent(level = 4)

        fireBatteryBroadcast(null)
        fireBatteryBroadcast(batteryIntent(level = 20, plugged = null))

        assertEquals(2, criticalCount)
        assertEquals(4 to BatteryStatus.DISCHARGING, deviceInfoHelper.getCachedBatteryStatus())
        verify(exactly = 2) { context.registerReceiver(null, any()) }
    }

    @Test
    fun `registration seeds the report and the delivered sticky triggers the initial critical callback`() {
        val initial = batteryIntent(level = 4)
        every { ContextCompat.registerReceiver(context, any(), any(), ContextCompat.RECEIVER_NOT_EXPORTED) } returns initial

        monitor.start()

        assertEquals(4 to BatteryStatus.DISCHARGING, deviceInfoHelper.getCachedBatteryStatus())
        assertEquals(0, criticalCount)

        fireBatteryBroadcast(initial)

        assertEquals(1, criticalCount)
        verify(exactly = 0) { context.registerReceiver(null, any()) }
    }

    @Test
    fun `a late battery broadcast cannot reseed the report after stop`() {
        monitor.start()
        fireBatteryBroadcast(batteryIntent(level = 80))
        monitor.stop()
        every { context.registerReceiver(null, any()) } returns batteryIntent(level = 60)

        fireBatteryBroadcast(batteryIntent(level = 4))

        assertEquals(0, criticalCount)
        assertEquals(60 to BatteryStatus.DISCHARGING, deviceInfoHelper.getCachedBatteryStatus())
    }

    @Test
    fun `start is idempotent and stop unregisters once`() {
        monitor.start()
        monitor.start()
        monitor.stop()
        monitor.stop()

        verify(exactly = 1) { ContextCompat.registerReceiver(context, any(), any(), ContextCompat.RECEIVER_NOT_EXPORTED) }
        verify(exactly = 1) { context.unregisterReceiver(any()) }
    }

    @Test
    fun `stop without start does not unregister`() {
        monitor.stop()

        verify(exactly = 0) { context.unregisterReceiver(any()) }
    }

    private fun batteryIntent(
        level: Int,
        plugged: Int? = 0,
        status: Int = BatteryManager.BATTERY_STATUS_DISCHARGING,
    ): Intent = mockk {
        every { action } returns Intent.ACTION_BATTERY_CHANGED
        every { getIntExtra(BatteryManager.EXTRA_LEVEL, any()) } returns level
        every { getIntExtra(BatteryManager.EXTRA_SCALE, any()) } returns 100
        every { getIntExtra(BatteryManager.EXTRA_PLUGGED, any()) } answers { plugged ?: secondArg() }
        every { getIntExtra(BatteryManager.EXTRA_STATUS, any()) } returns status
    }
}
