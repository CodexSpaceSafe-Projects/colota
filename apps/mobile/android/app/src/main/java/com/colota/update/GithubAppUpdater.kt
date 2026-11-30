/**
 * Copyright (C) 2026 Max Dietrich
 * Licensed under the GNU AGPLv3. See LICENSE in the project root for details.
 */

package com.Colota.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.Colota.BuildConfig
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest

internal data class GithubUpdate(val versionCode: Long, val assetPath: String, val sha256: String) {
    companion object {
        private val stableVersion = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")
        private val sha256Hex = Regex("[0-9a-f]{64}")

        fun fromJson(json: String, flavor: String, installedCode: Long): GithubUpdate? {
            val manifest = JSONObject(json)
            val code = manifest.getLong("versionCode")
            require(code in 1..2_100_000_000) { "Invalid update version code" }
            if (code <= installedCode) return null

            val version = manifest.getString("versionName")
            require(stableVersion.matches(version) && flavor in setOf("gms", "foss")) { "Invalid update version or build flavor" }
            val sha256 = manifest.getJSONObject("sha256").getString(flavor)
            require(sha256Hex.matches(sha256)) { "Invalid update checksum" }
            return GithubUpdate(code, "download/v$version/app-$flavor-release.apk", sha256)
        }
    }
}

internal class GithubAppUpdater(private val context: Context) {

    /** Returns a verified APK that can be shared with the system installer. */
    fun downloadLatest(): File? {
        val manifest = request("latest/download/colota-update.json", allowMissing = true) { input ->
            ByteArrayOutputStream().apply { input.copyLimited(this, MAX_MANIFEST_BYTES) }.toString(Charsets.UTF_8.name())
        } ?: return null
        val update = GithubUpdate.fromJson(manifest, BuildConfig.FLAVOR, BuildConfig.VERSION_CODE.toLong()) ?: return null

        val directory = File(context.cacheDir, "app-updates").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - CACHE_LIFETIME_MS
        directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }

        val apk = File.createTempFile("colota-", ".apk", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            request(update.assetPath) { input ->
                apk.outputStream().use { output ->
                    DigestInputStream(input, digest).copyLimited(output, MAX_APK_BYTES)
                }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            check(checksum == update.sha256) { "Update APK checksum mismatch" }
            verifyPackage(apk, update.versionCode)
            return apk
        } catch (e: Exception) {
            apk.delete()
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(apk: File, versionCode: Long) {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive = manager.getPackageArchiveInfo(apk.path, flags) ?: error("Invalid update APK")
        val installed = manager.getPackageInfo(context.packageName, flags)
        check(archive.packageName == installed.packageName &&
            PackageInfoCompat.getLongVersionCode(archive) == versionCode &&
            versionCode > PackageInfoCompat.getLongVersionCode(installed)) { "Unexpected update package or version" }
        val installedSigners = installed.apkSigners()
        check(installedSigners.isNotEmpty() && archive.apkSigners() == installedSigners) {
            "Update APK signature differs from the installed application"
        }
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.apkSigners(): Set<Signature> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.apkContentsSigners
        } else {
            signatures
        }
        return signatures.orEmpty().toSet()
    }

    private fun <T> request(path: String, allowMissing: Boolean = false, read: (InputStream) -> T): T? {
        var uri = URI.create(RELEASES_BASE_URL + path)
        repeat(6) {
            check(uri.scheme == "https" && uri.host in RELEASE_HOSTS && uri.userInfo == null &&
                (uri.port == -1 || uri.port == 443)) { "Unexpected update download host" }
            val connection = (uri.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            try {
                when (val status = connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: error("Missing update redirect")
                        uri = uri.resolve(location)
                    }
                    404 -> if (allowMissing) return null else error("Update APK is unavailable")
                    else -> error("GitHub update request failed (HTTP $status)")
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Too many update redirects")
    }

    private fun InputStream.copyLimited(output: OutputStream, limit: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) return
            total += read
            check(total <= limit) { "Update download exceeds the size limit" }
            output.write(buffer, 0, read)
        }
    }

    companion object {
        private const val RELEASES_BASE_URL = "https://github.com/CodexSpaceSafe-Projects/colota/releases/"
        private val RELEASE_HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
        private const val MAX_MANIFEST_BYTES = 16 * 1024L
        private const val MAX_APK_BYTES = 256 * 1024 * 1024L
        private const val CACHE_LIFETIME_MS = 24 * 60 * 60 * 1000L
    }
}
