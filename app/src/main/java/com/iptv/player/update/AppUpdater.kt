package com.iptv.player.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.iptv.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String,
    val isUpdateAvailable: Boolean
)

class AppUpdater(private val context: Context) {

    private val prefs = context.getSharedPreferences("iptv_updater", Context.MODE_PRIVATE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun getManifestUrl(): String {
        val saved = prefs.getString(KEY_MANIFEST_URL, "")?.trim().orEmpty()
        return saved.ifEmpty { DEFAULT_MANIFEST_URL }
    }

    fun saveManifestUrl(url: String) {
        prefs.edit().putString(KEY_MANIFEST_URL, url.trim()).apply()
    }

    suspend fun checkForUpdate(urlOverride: String? = null): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val url = (urlOverride ?: getManifestUrl()).trim()
        if (url.isEmpty()) return@withContext null

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "IPTVPlayerAndroid/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Update server returned HTTP ${response.code}")
            }
            val bodyStr = response.body?.string() ?: throw IOException("Empty update response")
            val json = JSONObject(bodyStr)

            if (json.has("assets") && json.has("tag_name")) {
                parseGitHubRelease(json)
            } else {
                parseVersionJson(json)
            }
        }
    }

    private fun parseVersionJson(json: JSONObject): AppUpdateInfo {
        val remoteCode = json.optInt("versionCode", 0)
        val remoteName = json.optString("versionName", remoteCode.toString())
        val apkUrl = json.optString("apkUrl", "")
        val changelog = json.optString("changelog", "New update available.")

        if (apkUrl.isBlank()) {
            throw IOException("Missing apkUrl in version.json")
        }

        val hasUpdate = remoteCode > BuildConfig.VERSION_CODE ||
            compareVersionNames(remoteName, BuildConfig.VERSION_NAME) > 0

        return AppUpdateInfo(
            versionCode = remoteCode,
            versionName = remoteName,
            apkUrl = apkUrl,
            changelog = changelog,
            isUpdateAvailable = hasUpdate
        )
    }

    private fun parseGitHubRelease(json: JSONObject): AppUpdateInfo {
        val tag = json.optString("tag_name", "").removePrefix("v").removePrefix("V").trim()
        val changelog = json.optString("body", "").ifBlank { "New GitHub release available." }
        val assets = json.optJSONArray("assets")

        var apkUrl = ""
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url", "")
                    break
                }
            }
        }

        if (apkUrl.isBlank()) {
            throw IOException("No .apk asset found in GitHub release $tag")
        }

        val hasUpdate = compareVersionNames(tag, BuildConfig.VERSION_NAME) > 0

        return AppUpdateInfo(
            versionCode = BuildConfig.VERSION_CODE + if (hasUpdate) 1 else 0,
            versionName = tag.ifEmpty { "Latest" },
            apkUrl = apkUrl,
            changelog = changelog,
            isUpdateAvailable = hasUpdate
        )
    }

    suspend fun downloadApk(
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "app-update.apk")
        val tempFile = File(updatesDir, "app-update.apk.tmp")

        val request = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "IPTVPlayerAndroid/${BuildConfig.VERSION_NAME}")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Download failed: HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty APK response")
            val totalBytes = body.contentLength()

            body.byteStream().use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReported = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0) {
                            val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                }
            }
        }

        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            throw IOException("Failed to prepare downloaded APK")
        }
        targetFile
    }

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun installApk(apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun compareVersionNames(remote: String, local: String): Int {
        val rParts = remote.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val lParts = local.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://raw.githubusercontent.com/shashikanttripathi580/live-tv-iptv/main/version.json"
        private const val KEY_MANIFEST_URL = "manifest_url"
    }
}
