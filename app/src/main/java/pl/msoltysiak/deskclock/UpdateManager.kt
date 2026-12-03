@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException


data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String,
    val changelog: String,
    val channel: String
) {
    fun toJson(): String = JSONObject().apply {
        put("versionCode", versionCode)
        put("versionName", versionName)
        put("url", url)
        put("sha256", sha256)
        put("changelog", changelog)
        put("channel", channel)
    }.toString()

    companion object {
        fun fromJson(text: String, expectedChannel: String): UpdateInfo {
            val json = JSONObject(text)
            val code = json.getInt("versionCode")
            val name = json.getString("versionName").trim()
            val url = json.getString("url").trim()
            val sha = json.getString("sha256").trim().lowercase()
            val notes = json.optString("changelog", "").trim()
            if (code <= 0 || name.isBlank()) throw IOException("Nieprawidłowa wersja w update.json")
            if (!url.startsWith("https://raw.githubusercontent.com/panZaba/DeskClock-releases/")) {
                throw IOException("Nieprawidłowy adres APK w update.json")
            }
            if (!sha.matches(Regex("[0-9a-f]{64}"))) throw IOException("Nieprawidłowy SHA-256 w update.json")
            val channel = json.optString("channel", expectedChannel)
            return UpdateInfo(code, name, url, sha, notes, channel)
        }
    }
}

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    object UpToDate : UpdateCheckResult()
    object Skipped : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

object UpdateManager {
    const val CHANNEL_STABLE = "stable"
    const val CHANNEL_BETA = "beta"
    private const val KEY_CHANNEL = "update_channel"
    private const val KEY_LAST_CHECK = "ota_last_check"
    private const val KEY_LAST_ERROR = "ota_last_error"
    private const val KEY_CACHED = "ota_cached_update"
    private const val RELEASE_BASE = "https://raw.githubusercontent.com/panZaba/DeskClock-releases/main"

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var checking = false

    fun channel(context: Context): String {
        val value = Prefs(context).sp.getString(KEY_CHANNEL, CHANNEL_STABLE)
        return if (value == CHANNEL_BETA) CHANNEL_BETA else CHANNEL_STABLE
    }

    fun lastCheck(context: Context): Long = Prefs(context).sp.getLong(KEY_LAST_CHECK, 0L)
    fun lastError(context: Context): String = Prefs(context).sp.getString(KEY_LAST_ERROR, "").orEmpty()

    fun cachedUpdate(context: Context): UpdateInfo? {
        val expectedChannel = channel(context)
        val text = Prefs(context).sp.getString(KEY_CACHED, null) ?: return null
        return try {
            UpdateInfo.fromJson(text, expectedChannel).takeIf {
                it.channel == expectedChannel && it.versionCode > BuildConfig.VERSION_CODE
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isUpdateAvailable(context: Context): Boolean = cachedUpdate(context) != null

    fun clearCached(context: Context) {
        Prefs(context).sp.edit().remove(KEY_CACHED).remove(KEY_LAST_ERROR).remove(KEY_LAST_CHECK).apply()
    }

    fun check(context: Context, callback: (UpdateCheckResult) -> Unit) {
        val app = context.applicationContext
        synchronized(this) {
            if (checking) {
                deliver(callback, UpdateCheckResult.Skipped)
                return
            }
            checking = true
        }
        val selectedChannel = channel(app)
        Thread {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) { }
            val result: UpdateCheckResult = try {
                val body = UpdateNetwork.getText(app, "$RELEASE_BASE/$selectedChannel/update.json")
                val info = UpdateInfo.fromJson(body, selectedChannel)
                val edit = Prefs(app).sp.edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .remove(KEY_LAST_ERROR)
                if (info.versionCode > BuildConfig.VERSION_CODE) {
                    edit.putString(KEY_CACHED, info.toJson()).apply()
                    UpdateCheckResult.Available(info)
                } else {
                    edit.remove(KEY_CACHED).apply()
                    UpdateCheckResult.UpToDate
                }
            } catch (e: Exception) {
                val message = e.message?.take(240) ?: e.javaClass.simpleName
                Prefs(app).sp.edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .putString(KEY_LAST_ERROR, message)
                    .apply()
                UpdateCheckResult.Error(message)
            }
            checking = false
            deliver(callback, result)
        }.apply { name = "DeskClock-update-network"; isDaemon = true }.start()
    }

    fun installationAllowed(context: Context): Boolean {
        return when {
            Build.VERSION.SDK_INT >= 26 -> context.packageManager.canRequestPackageInstalls()
            Build.VERSION.SDK_INT >= 17 -> Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.INSTALL_NON_MARKET_APPS,
                0
            ) == 1
            else -> Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.INSTALL_NON_MARKET_APPS,
                0
            ) == 1
        }
    }

    fun openInstallationSettings(activity: Activity) {
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        activity.startActivity(intent)
    }

    fun downloadAndInstall(
        activity: Activity,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) { }
            try {
                val dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: File(activity.filesDir, "updates")
                if (!dir.exists() && !dir.mkdirs()) throw IOException("Nie można utworzyć katalogu aktualizacji")
                val apk = File(dir, "DeskClock-${info.versionCode}.apk")
                UpdateNetwork.downloadAndVerify(activity.applicationContext, info.url, apk, info.sha256) { percent ->
                    mainHandler.post { onProgress(percent) }
                }
                mainHandler.post {
                    try {
                        launchInstaller(activity, apk)
                    } catch (e: Exception) {
                        onError(e.message?.take(300) ?: e.javaClass.simpleName)
                    }
                }
            } catch (e: Exception) {
                val message = e.message?.take(300) ?: e.javaClass.simpleName
                Diag.log("OTA pobieranie: $message")
                mainHandler.post { onError(message) }
            }
        }.apply { name = "DeskClock-update-download"; isDaemon = true }.start()
    }

    private fun launchInstaller(activity: Activity, apk: File) {
        val uri = if (Build.VERSION.SDK_INT >= 24) {
            FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
        } else {
            Uri.fromFile(apk)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 24) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("DeskClock update", uri)
            }
        }
        activity.startActivity(intent)
    }

    private fun deliver(callback: (UpdateCheckResult) -> Unit, result: UpdateCheckResult) {
        mainHandler.post { callback(result) }
    }
}
