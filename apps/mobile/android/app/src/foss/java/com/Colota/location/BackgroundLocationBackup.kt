/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.location

import android.content.Context

/** The FOSS flavor has no Play services backup stream. */
@Suppress("UNUSED_PARAMETER")
object BackgroundLocationBackup {
    fun register(context: Context) = Unit
    fun unregister(context: Context) = Unit
}
