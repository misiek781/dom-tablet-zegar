package pl.msoltysiak.deskclock

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper

/** Lokalizacja z sieci (Wi-Fi / komórki) – bez Google Play Services, działa na Androidzie 4.4. */
object LocationHelper {

    fun hasPermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasFinePermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun request(c: Context, onResult: (Double, Double) -> Unit, onError: (String) -> Unit) {
        if (!hasPermission(c)) { onError("brak uprawnienia do lokalizacji"); return }
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var best: Location? = null
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p)
                val b = best
                if (l != null && (b == null || l.time > b.time)) best = l
            } catch (e: Exception) { /* dostawca niedostępny */ }
        }
        val found = best
        if (found != null) onResult(found.latitude, found.longitude)
        val fresh = found != null && System.currentTimeMillis() - found.time < 6 * 3600_000L

        if (!fresh) {
            val networkOn = try { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) } catch (e: Exception) { false }
            if (networkOn) {
                try {
                    lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, object : LocationListener {
                        override fun onLocationChanged(location: Location) { onResult(location.latitude, location.longitude) }
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) {}
                    }, Looper.getMainLooper())
                } catch (e: Exception) {
                    if (found == null) onError("lokalizacja niedostępna: ${e.message}")
                }
            } else if (found == null) {
                onError("lokalizacja sieciowa wyłączona lub niedostępna")
            }
        }
    }
}
