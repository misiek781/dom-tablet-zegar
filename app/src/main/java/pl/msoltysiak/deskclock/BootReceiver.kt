package pl.msoltysiak.deskclock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val p = Prefs(c)
        val action = intent.action ?: return
        Diag.log("Zdarzenie systemowe: $action")
        CalendarSyncScheduler.schedule(c)
        if (!p.autostart) return
        // Android 10+: start z tła jest blokowany – działa tylko tryb ekranu startowego (system sam uruchamia launcher)
        if (Build.VERSION.SDK_INT >= 29 && p.launcherMode) return
        val delay = if (action == Intent.ACTION_MY_PACKAGE_REPLACED) 1500L else 8000L
        Restarter.scheduleStart(c, delay)
    }
}
