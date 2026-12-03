@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock

/** Best-effort recovery for the Wi-Fi APIs that Android exposed through Android 9. */
class WifiReconnect(private val context: Context, private val prefs: Prefs) {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var lastAttempt = 0L
    private var modernLogged = false

    fun tick() {
        if (!prefs.wifiReconnectEnabled) return
        val connected = isWifiConnected()
        if (connected) {
            val info = try { wifi.connectionInfo } catch (_: Throwable) { null }
            val id = info?.networkId ?: -1
            if (id >= 0 && id != prefs.lastWifiNetworkId) {
                prefs.rememberWifi(id, info?.ssid?.trim('"').orEmpty())
            }
            return
        }

        if (Build.VERSION.SDK_INT >= 29) {
            if (!modernLogged) {
                modernLogged = true
                Diag.log("Wi-Fi reconnect: Android 10+ pozostawiono mechanizmowi systemowemu")
            }
            return
        }

        val now = SystemClock.elapsedRealtime()
        val interval = prefs.wifiReconnectMinutes * 60_000L
        if (now - lastAttempt < interval) return
        lastAttempt = now

        val id = prefs.lastWifiNetworkId
        if (id < 0) {
            Diag.log("Wi-Fi reconnect: brak zapamiętanej działającej sieci")
            return
        }
        try {
            if (!wifi.isWifiEnabled) {
                Diag.log("Wi-Fi reconnect: Wi-Fi jest wyłączone; bez automatycznego włączania")
                return
            }
            val enabled = wifi.enableNetwork(id, true)
            val reconnect = wifi.reconnect()
            Diag.log("Wi-Fi reconnect: próba ${prefs.lastWifiSsid.ifBlank { "networkId=$id" }}; enable=$enabled reconnect=$reconnect")
        } catch (t: Throwable) {
            Diag.log("Wi-Fi reconnect: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun isWifiConnected(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetworkInfo
        n != null && n.isConnected && n.type == ConnectivityManager.TYPE_WIFI
    } catch (_: Throwable) { false }
}
