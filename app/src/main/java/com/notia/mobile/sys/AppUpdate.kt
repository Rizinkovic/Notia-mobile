package com.notia.mobile.sys

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import com.notia.mobile.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates are installed through Android's package installer. Android deliberately requires
 * the user to approve installs from this app; Notia never attempts a silent or privileged install.
 */
object AppUpdate {
    private const val PREFS = "notia_app_updates"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val KEY_BUILD = "download_build"
    private const val KEY_SHA256 = "download_sha256"
    private const val KEY_PENDING_URI = "pending_uri"
    private const val RELEASE_URL = "https://api.github.com/repos/Rizinkovic/Notia-mobile/releases/latest"

    fun checkAndDownload(activity: Activity, result: (String) -> Unit) {
        result(if (BuildConfig.VERSION_CODE > 100) "Checking for updates…" else "Checking for updates…")
        Thread {
            var message: String
            try {
                val connection = (URL(RELEASE_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Notia-Android-Updater")
                }
                val release = try {
                    if (connection.responseCode !in 200..299) throw IllegalStateException("GitHub returned HTTP ${connection.responseCode}")
                    JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                } finally { connection.disconnect() }

                val tag = release.optString("tag_name")
                val remoteBuild = Regex("android-build-(\\d+)").find(tag)?.groupValues?.get(1)?.toIntOrNull()
                    ?: throw IllegalStateException("The latest release has no valid Android build number.")
                val installedBuild = (BuildConfig.VERSION_CODE - 100).coerceAtLeast(0)
                if (remoteBuild <= installedBuild) {
                    message = if (com.notia.mobile.core.Store.lang == "fr") "Notia est déjà à jour." else "Notia is up to date."
                } else {
                    val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" }
                        ?: throw IllegalStateException("This phone's processor type is not supported by this release.")
                    val assets = release.optJSONArray("assets") ?: throw IllegalStateException("No APK is attached to this release.")
                    var asset: JSONObject? = null
                    for (i in 0 until assets.length()) {
                        val candidate = assets.getJSONObject(i)
                        if (candidate.optString("name").endsWith("-$abi.apk")) { asset = candidate; break }
                    }
                    val apk = asset ?: throw IllegalStateException("No APK is available for $abi.")
                    val downloadUrl = apk.optString("browser_download_url")
                    val name = apk.optString("name")
                    val digest = apk.optString("digest").removePrefix("sha256:").lowercase()
                    if (!downloadUrl.startsWith("https://github.com/") || digest.length != 64 || name.isBlank())
                        throw IllegalStateException("The release APK is missing its secure download details.")

                    val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    val previousId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
                    if (previousId >= 0 && prefs.getInt(KEY_BUILD, -1) == remoteBuild) {
                        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        val query = DownloadManager.Query().setFilterById(previousId)
                        dm.query(query)?.use { cursor ->
                            if (cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_RUNNING) {
                                message = if (com.notia.mobile.core.Store.lang == "fr") "Téléchargement de la mise à jour déjà en cours." else "The update is already downloading."
                                activity.runOnUiThread { result(message) }
                                return@Thread
                            }
                        }
                    }

                    val request = DownloadManager.Request(Uri.parse(downloadUrl)).apply {
                        setTitle("Notia update · $tag")
                        setDescription(if (com.notia.mobile.core.Store.lang == "fr") "Téléchargement de la mise à jour Android" else "Downloading the Android update")
                        setMimeType("application/vnd.android.package-archive")
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setAllowedOverMetered(true)
                        setAllowedOverRoaming(false)
                        setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, name)
                    }
                    val id = (activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                    prefs.edit().putLong(KEY_DOWNLOAD_ID, id).putInt(KEY_BUILD, remoteBuild).putString(KEY_SHA256, digest).remove(KEY_PENDING_URI).apply()
                    message = if (com.notia.mobile.core.Store.lang == "fr") "Téléchargement de Notia $tag lancé. Android vous proposera l’installation une fois le fichier vérifié." else "Notia $tag is downloading. Android will ask you to install it after the APK is verified."
                }
            } catch (e: Throwable) {
                message = (if (com.notia.mobile.core.Store.lang == "fr") "Échec de la recherche de mise à jour : " else "Update check failed: ") + (e.message ?: "network error")
            }
            activity.runOnUiThread { if (!activity.isFinishing) result(message) }
        }.start()
    }

    /** Called by the system download receiver. The APK is not offered to Android until its SHA-256 matches GitHub. */
    internal fun onDownloadComplete(context: Context, downloadId: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_DOWNLOAD_ID, -1L) != downloadId) return
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterById(downloadId)
        dm.query(query)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) {
                prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_SHA256).apply()
                return
            }
        }
        val uri = dm.getUriForDownloadedFile(downloadId) ?: return
        val expected = prefs.getString(KEY_SHA256, null) ?: return
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            } ?: throw IllegalStateException("Downloaded APK cannot be opened")
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expected, ignoreCase = true)) throw SecurityException("APK checksum does not match the GitHub release.")
            prefs.edit().putString(KEY_PENDING_URI, uri.toString()).apply()
            // If Notia is in the foreground Android can show the installer immediately. Otherwise
            // the pending update is picked up the next time MainActivity resumes.
            installPending(context)
        } catch (_: Throwable) {
            dm.remove(downloadId)
            prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_SHA256).remove(KEY_PENDING_URI).apply()
        }
    }

    fun installPending(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PENDING_URI, null) ?: return
        val uri = Uri.parse(raw)
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(settings) } catch (_: Throwable) {}
            return
        }
        val install = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(install) } catch (_: Throwable) { /* keep the verified APK for the next attempt */ }
    }
}

class NotiaUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id < 0) return
        val pending = goAsync()
        Thread {
            try { AppUpdate.onDownloadComplete(context.applicationContext, id) }
            finally { pending.finish() }
        }.start()
    }
}
