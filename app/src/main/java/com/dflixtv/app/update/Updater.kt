package com.dflixtv.app.update

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.dflixtv.app.BuildConfig
import com.dflixtv.app.DflixApp
import com.dflixtv.app.data.DflixApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Self-update from GitHub Releases. CI publishes a release tagged `v1.0.<build>` with the APK
 * attached on every push to main; the trailing build number is compared with our versionCode.
 */
object Updater {
    /** Launch checks happen at most this often. */
    private const val CHECK_INTERVAL_MS = 60 * 60 * 1000L
    /** While the app stays open (a TV can run for days), check again this often. */
    private const val RECHECK_WHILE_OPEN_MS = 6 * 60 * 60 * 1000L
    /** "Later" hides that version's prompt for this long. */
    private const val SNOOZE_MS = 12 * 60 * 60 * 1000L

    @Serializable
    private data class Release(val tag_name: String, val name: String? = null, val body: String? = null, val assets: List<Asset> = emptyList())

    @Serializable
    private data class Asset(val name: String, val browser_download_url: String, val size: Long = 0)

    private data class Update(val versionCode: Int, val release: Release, val apk: Asset)

    /** Checks on launch and then every few hours for as long as the app is open. */
    suspend fun keepChecking(context: Context) {
        if (!BuildConfig.SELF_UPDATE) return
        while (true) {
            checkIfDue(context)
            delay(RECHECK_WHILE_OPEN_MS)
        }
    }

    private suspend fun checkIfDue(context: Context) {
        val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_check", 0) < CHECK_INTERVAL_MS) return
        prefs.edit { putLong("last_check", now) }
        val update = runCatching { findUpdate() }.getOrNull() ?: return
        val snoozed = prefs.getInt("snoozed_code", 0) == update.versionCode && now < prefs.getLong("snoozed_until", 0)
        if (!snoozed) (context as? Activity)?.let { prompt(it, update) }
    }

    /** Manual check from Settings; returns a status line. */
    suspend fun checkNow(context: Context): String {
        val update = try {
            findUpdate()
        } catch (e: Exception) {
            return "Check failed: ${e.message}"
        } ?: return "You have the latest version"
        (context as? Activity)?.let { prompt(it, update) }
        return "Update ${update.release.tag_name} available"
    }

    /**
     * Finds the latest release without the GitHub REST API: unauthenticated API calls are
     * limited to 60/hour per IP, which TVs behind one router (or CGNAT) exhaust quickly —
     * that surfaced as "GitHub HTTP 403". The web redirect has no such limit:
     * HEAD /releases/latest lands on /releases/tag/v1.0.N, and the APK is always at the
     * fixed /releases/latest/download/dflix-tv.apk URL. Trade-off: no release-notes body.
     */
    private suspend fun findUpdate(): Update? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest")
            .head()
            .build()
        val tag = DflixApp.http.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null // no releases yet
            if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
            tagFromPath(response.request.url.encodedPath)
        } ?: return@withContext null
        val code = versionCodeFromTag(tag) ?: return@withContext null
        val apk = Asset(
            name = "dflix-tv.apk",
            browser_download_url = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest/download/dflix-tv.apk",
            size = 0,
        )
        val release = Release(tag_name = tag, name = tag, body = null, assets = listOf(apk))
        if (code > BuildConfig.VERSION_CODE) Update(code, release, apk) else null
    }

    /** "/ruhul0/dflix-mod/releases/tag/v1.0.31" -> "v1.0.31" */
    internal fun tagFromPath(path: String): String? =
        path.substringAfter("/tag/", "").takeIf { it.isNotBlank() }?.substringBefore("/")

    internal fun versionCodeFromTag(tag: String?): Int? =
        tag?.let { Regex("""(\d+)$""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    private fun prompt(activity: Activity, update: Update) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Update available: ${update.release.tag_name}")
            .setMessage(update.release.body?.let(::unwrap)?.take(800)?.ifBlank { null } ?: "A new version of DFLIX TV is ready.")
            .setPositiveButton("Install") { _, _ -> download(activity, update) }
            .setNegativeButton("Later") { _, _ ->
                activity.getSharedPreferences("updater", Context.MODE_PRIVATE).edit {
                    putInt("snoozed_code", update.versionCode)
                    putLong("snoozed_until", System.currentTimeMillis() + SNOOZE_MS)
                }
            }
            .show()
    }

    /** Release notes come from commit messages wrapped at 72 columns; rejoin lines within paragraphs. */
    internal fun unwrap(text: String): String =
        text.replace("\r\n", "\n").split(Regex("\n{2,}")).joinToString("\n\n") { it.trim().replace(Regex("\\s*\n\\s*"), " ") }

    private fun download(activity: Activity, update: Update) {
        val progress = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage("Downloading update…")
            .setCancelable(false)
            .show()
        Thread {
            val result = runCatching {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val file = File(dir, "dflixtv-${update.versionCode}.apk")
                DflixApp.http.newCall(Request.Builder().url(update.apk.browser_download_url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val total = response.body.contentLength().takeIf { it > 0 } ?: update.apk.size
                    var lastPercent = -1
                    file.outputStream().use { out ->
                        response.body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                val percent = if (total > 0) (done * 100 / total).toInt() else -1
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    val text = if (percent >= 0) "Downloading update… $percent%" else "Downloading update… ${done / (1 shl 20)} MB"
                                    activity.runOnUiThread { progress.setMessage(text) }
                                }
                            }
                        }
                    }
                }
                file
            }
            activity.runOnUiThread {
                progress.dismiss()
                result.onSuccess { install(activity, it) }
                    .onFailure { Toast.makeText(activity, "Update failed: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun install(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(activity, "Allow installing apps from DFLIX TV, then use Settings > Check for updates.", Toast.LENGTH_LONG).show()
            runCatching {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                )
            }
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", apk)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
