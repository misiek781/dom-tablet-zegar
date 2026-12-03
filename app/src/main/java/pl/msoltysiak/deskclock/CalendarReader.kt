package pl.msoltysiak.deskclock

import android.Manifest
import android.accounts.Account
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class CalInfo(
    val id: Long,
    val name: String,
    val account: String,
    val accountType: String,
    val color: Int,
    val holiday: Boolean,
    val primary: Boolean
)

/** Odczyt kalendarzy zsynchronizowanych na urządzeniu (konto Google) – bez logowania w aplikacji. */
object CalendarReader {

    fun hasPermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun listCalendars(c: Context): List<CalInfo> {
        if (!hasPermission(c)) return emptyList()
        val out = ArrayList<CalInfo>()
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.OWNER_ACCOUNT
        )
        try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val id = cur.getLong(0)
                    val name = cur.getString(1) ?: "?"
                    val acc = cur.getString(2) ?: ""
                    val accountType = cur.getString(3) ?: ""
                    val color = if (cur.isNull(4)) 0xFF888888.toInt() else cur.getInt(4)
                    val owner = cur.getString(5) ?: ""
                    val low = (name + " " + owner).lowercase(Locale.ROOT)
                    val holiday = low.contains("holiday@group.v.calendar.google.com") ||
                        low.contains("święta") || low.contains("swieta") || low.contains("holiday")
                    out.add(CalInfo(id, name, acc, accountType, color, holiday, owner.equals(acc, ignoreCase = true)))
                }
            }
        } catch (e: Exception) {
            Diag.log("Kalendarz – lista: ${e.message}")
        }
        return out.sortedWith(compareBy<CalInfo>({ !it.holiday }, { it.account }, { it.name }))
    }

    /** Domyślnie: kalendarze świąt + główne kalendarze kont. */
    fun selectedIds(prefs: Prefs, list: List<CalInfo>): Set<String> {
        val stored = try { prefs.sp.getStringSet("cal_ids", null) } catch (e: ClassCastException) { null }
        if (stored != null) return stored
        return list.filter { it.holiday || it.primary }.map { it.id.toString() }.toSet()
    }

    /** Tekst linii kalendarza na dziś: same tytuły, rozdzielone " · ". */
    fun todayText(c: Context, prefs: Prefs, now: Long): String {
        if (!prefs.calEnabled || !hasPermission(c)) return ""
        val list = listCalendars(c)
        if (list.isEmpty()) return ""
        val ids = selectedIds(prefs, list).mapNotNull { it.toLongOrNull() }.toSet()
        if (ids.isEmpty()) return ""
        val holidayIds = list.filter { it.holiday }.map { it.id }.toSet()

        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH)
        val d = cal.get(Calendar.DAY_OF_MONTH)
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val dayStart = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 1)
        val dayEnd = cal.timeInMillis

        // wydarzenia całodniowe są zapisane w UTC (północ–północ)
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        utc.clear()
        utc.set(y, m, d, 0, 0, 0)
        val utcDay = utc.timeInMillis

        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, dayStart - 2 * 86_400_000L)
        ContentUris.appendId(b, dayEnd + 2 * 86_400_000L)
        val proj = arrayOf("title", "begin", "end", "allDay", "calendar_id", "eventStatus", "selfAttendeeStatus")

        class Item(val title: String, val begin: Long, val allDay: Boolean, val holiday: Boolean)
        val items = ArrayList<Item>()
        try {
            c.contentResolver.query(b.build(), proj, null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val title = (cur.getString(0) ?: "").trim()
                    if (title.isEmpty()) continue
                    val begin = cur.getLong(1)
                    val end = cur.getLong(2)
                    val allDay = cur.getInt(3) == 1
                    val calId = cur.getLong(4)
                    if (calId !in ids) continue
                    if (!cur.isNull(5) && cur.getInt(5) == 2) continue // anulowane
                    if (!cur.isNull(6) && cur.getInt(6) == 2) continue // odrzucone
                    val show = if (allDay) {
                        begin <= utcDay && end > utcDay
                    } else {
                        begin < dayEnd && end > now && end > dayStart
                    }
                    if (show) items.add(Item(title, begin, allDay, calId in holidayIds))
                }
            }
        } catch (e: Exception) {
            Diag.log("Kalendarz – odczyt: ${e.message}")
            return ""
        }
        val sorted = items.sortedWith(compareBy<Item>({ !(it.allDay && it.holiday) }, { !it.allDay }, { it.begin }))
        val seen = HashSet<String>()
        return sorted.map { it.title }.filter { seen.add(it.lowercase(Locale.ROOT)) }.joinToString("  ·  ")
    }
}

/**
 * Przekazuje systemowemu adapterowi Google jednorazowe żądania synchronizacji dla kont,
 * do których należą kalendarze wybrane w DeskClocku. Samo requestSync nie potwierdza
 * pobrania danych: o wykonaniu i dostępie do sieci ostatecznie decyduje Android/Google.
 */
object CalendarSyncRequester {
    private const val GOOGLE_ACCOUNT_TYPE = "com.google"

    fun requestSelected(context: Context) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (CalendarSyncScheduler.intervalMinutes(app) <= 0) return
        if (!CalendarReader.hasPermission(app)) {
            Diag.log("Synchronizacja kalendarza: brak uprawnienia READ_CALENDAR – pomijam")
            return
        }

        val calendars = CalendarReader.listCalendars(app)
        val selectedIds = CalendarReader.selectedIds(prefs, calendars)
        val accounts = calendars.asSequence()
            .filter { selectedIds.contains(it.id.toString()) }
            .filter { it.accountType == GOOGLE_ACCOUNT_TYPE }
            .filter { it.account.isNotBlank() }
            .map { Account(it.account, it.accountType) }
            .distinctBy { "${it.type}\u0000${it.name}" }
            .toList()

        if (accounts.isEmpty()) {
            Diag.log("Synchronizacja kalendarza: brak konta Google w wybranych kalendarzach – pomijam")
            return
        }

        var accepted = 0
        var rejected = 0
        for (account in accounts) {
            try {
                val extras = Bundle().apply {
                    putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                }
                ContentResolver.requestSync(account, CalendarContract.AUTHORITY, extras)
                accepted++
                Diag.log("Synchronizacja kalendarza: żądanie dla ${account.name} przekazane systemowi")
            } catch (e: SecurityException) {
                rejected++
                Diag.log("Synchronizacja kalendarza: żądanie dla ${account.name} odrzucone – brak uprawnienia")
            } catch (e: Exception) {
                rejected++
                Diag.log("Synchronizacja kalendarza: żądanie dla ${account.name} nieudane – ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        Diag.log("Synchronizacja kalendarza: wynik przekazania żądań – przyjęte $accepted, odrzucone $rejected")
    }
}

/** Jednorazowy alarm jest ponawiany po każdym wykonaniu, więc od razu uwzględnia zmianę interwału. */
object CalendarSyncScheduler {
    private const val REQUEST_CODE = 6143
    private const val KEY_DUE_AT = "calendar_sync_due_at"

    fun schedule(context: Context) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val alarm = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(app)
        alarm.cancel(pending)

        val minutes = intervalMinutes(app)
        if (minutes <= 0) {
            prefs.sp.edit().remove(KEY_DUE_AT).apply()
            return
        }

        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
        prefs.sp.edit().putLong(KEY_DUE_AT, triggerAt).apply()
        if (Build.VERSION.SDK_INT >= 23) {
            // Alarm może obudzić aplikację w Doze, ale Android nadal może go ograniczyć/opóźnić.
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarm.set(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun intervalMinutes(context: Context): Int {
        val value = try {
            Prefs(context).sp.getString("cal_sync_minutes", "5")
        } catch (_: ClassCastException) {
            "5"
        }
        return when (value) {
            "5" -> 5
            "15" -> 15
            "60" -> 60
            else -> 0
        }
    }

    fun dueAt(context: Context): Long = Prefs(context).sp.getLong(KEY_DUE_AT, 0L)

    private fun pendingIntent(context: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, CalendarSyncReceiver::class.java),
            flags
        )
    }
}

class CalendarSyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (CalendarSyncScheduler.intervalMinutes(app) <= 0) {
            CalendarSyncScheduler.schedule(app)
            return
        }

        val now = System.currentTimeMillis()
        val due = CalendarSyncScheduler.dueAt(app)
        val delaySeconds = if (due > 0L) ((now - due).coerceAtLeast(0L) / 1000L) else 0L
        Diag.log("Synchronizacja kalendarza: alarm wykonany, opóźnienie ${delaySeconds} s")

        val pendingResult = goAsync()
        try {
            Thread {
                try {
                    CalendarSyncRequester.requestSelected(app)
                } finally {
                    CalendarSyncScheduler.schedule(app)
                    pendingResult.finish()
                }
            }.start()
        } catch (e: Exception) {
            Diag.log("Synchronizacja kalendarza: nie udało się uruchomić zadania – ${e.message}")
            CalendarSyncScheduler.schedule(app)
            pendingResult.finish()
        }
    }
}
