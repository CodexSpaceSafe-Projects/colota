/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GithubUpdateTest {
    private val gmsHash = "a".repeat(64)
    private val fossHash = "b".repeat(64)

    private fun manifest(version: String = "1.23.0", gms: String = gmsHash) = """
        {"versionCode":56,"versionName":"$version","sha256":{"gms":"$gms","foss":"$fossHash"}}
    """.trimIndent()

    @Test
    fun `uses the universal asset and checksum for the installed flavor`() {
        assertEquals(GithubUpdate(56, "download/v1.23.0/app-gms-release.apk", gmsHash),
            GithubUpdate.fromJson(manifest(), "gms", 55))
        assertEquals(GithubUpdate(56, "download/v1.23.0/app-foss-release.apk", fossHash),
            GithubUpdate.fromJson(manifest(), "foss", 55))
    }

    @Test
    fun `does not offer the same version or a downgrade`() {
        assertNull(GithubUpdate.fromJson(manifest(), "gms", 56))
        assertNull(GithubUpdate.fromJson(manifest(), "gms", 57))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a version that cannot be used in a download path`() {
        GithubUpdate.fromJson(manifest(version = "../../different-release"), "gms", 55)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects metadata without a valid checksum`() {
        GithubUpdate.fromJson(manifest(gms = "invalid"), "gms", 55)
    }
}
