/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Periodic check that the service the user asked for is actually alive.
 *
 * The system delivers this alarm even when the app process has died. The alarm
 * grants the power allowlist but not the foreground-service background-start exemption, so the
 * direct restart only succeeds when the app is exempt from battery optimisation. Otherwise the
 * user gets a notification that recovers tracking when they tap it.
 */
class TrackingWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        TrackingWatchdogRecovery.check(context, TrackingWatchdogRecovery.Source.ALARM)
    }
}
