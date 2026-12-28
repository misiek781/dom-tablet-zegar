@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Urodziny jednej osoby z kontaktów: tylko imię i data ([year] = null, gdy kontakt nie ma roku). */
data class BirthdayEntry(val name: String, val month: Int, val day: Int, val year: Int?)

/** Najbliższe urodziny: data obchodów (29 lutego w roku nieprzestępnym = 28 lutego), za ile dni, który raz. */
data class UpcomingBirthday(
    val name: String,
    val year: Int,
    val month: Int,
    val day: Int,
    val daysUntil: Int,
    val age: Int?
) {
    val today get() = daysUntil == 0
}

/** Gotowe teksty kafelka urodzin. [full] – Panorama i Ramka, [short] – nagłówki sekcji Dom i Pogoda. */
class BirthdayBadge(
    val full: String,
    val short: String,
    val today: Boolean,
    val all: List<UpcomingBirthday>
)

/** Wynik odczytu kontaktów; [skipped] = liczba dat w nieznanym formacie. */
class BirthdayRead(val entries: List<BirthdayEntry>, val skipped: Int)

/** Logika urodzin bez dostępu do kontaktów (łatwa do sprawdzenia w testach). */
object Birthdays {
    private val FULL = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})(?:$|[T\s].*)""")
    private val NO_YEAR = Regex("""^--(\d{2})-?(\d{2})(?:$|[T\s].*)""")
    private val COMPACT = Regex("""^(\d{4})(\d{2})(\d{2})(?:$|[T\s].*)""")
    private val DOTTED = Regex("""^(\d{1,2})\.(\d{1,2})\.(\d{4})(?:$|\s.*)""")

    /** Rok od 1900 traktujemy jako znany; wcześniejszy (np. 1604 z iPhone'a) oznacza „bez roku”. */
    private const val MIN_YEAR = 1900

    /**
     * Data urodzin z kontaktu: „yyyy-MM-dd”, „--MM-dd”, „--MMdd”, „yyyyMMdd” i „dd.MM.yyyy”, także z czasem
     * po dacie. Błędna lub nieznana – null.
     */
    fun parse(raw: String?): BirthdayEntry? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        var year: Int? = null
        val month: Int
        val day: Int
        val full = FULL.matchEntire(value) ?: COMPACT.matchEntire(value)
        val noYear = NO_YEAR.matchEntire(value)
        val dotted = DOTTED.matchEntire(value)
        when {
            full != null -> {
                year = full.groupValues[1].toInt()
                month = full.groupValues[2].toInt()
                day = full.groupValues[3].toInt()
            }
            noYear != null -> {
                month = noYear.groupValues[1].toInt()
                day = noYear.groupValues[2].toInt()
            }
            dotted != null -> {
                day = dotted.groupValues[1].toInt()
                month = dotted.groupValues[2].toInt()
                year = dotted.groupValues[3].toInt()
            }
            else -> return null
        }
        if (month !in 1..12 || day < 1 || day > maxDay(month)) return null
        if (year != null && year < MIN_YEAR) year = null
        // 29 lutego w roku nieprzestępnym to błąd w danych; dzień zostaje, rok przestaje się liczyć.
        if (year != null && month == 2 && day == 29 && !isLeap(year)) year = null
        return BirthdayEntry("", month, day, year)
    }

    private fun maxDay(month: Int) = when (month) {
        2 -> 29
        4, 6, 9, 11 -> 30
        else -> 31
    }

    fun isLeap(year: Int) = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    /** Numer dnia (liczony w UTC, więc bez wpływu zmiany czasu). */
    private fun dayNumber(year: Int, month: Int, day: Int): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        utc.clear()
        utc.set(year, month - 1, day)
        return utc.timeInMillis / 86_400_000L
    }

    /**
     * Urodziny w ciągu [days] dni od dziś (0 = tylko dziś), posortowane od najbliższych.
     * Dzień „dziś” wyznacza [now] w strefie [zone].
     */
    fun upcoming(entries: List<BirthdayEntry>, now: Long, days: Int, zone: TimeZone = TimeZone.getDefault()): List<UpcomingBirthday> {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = now
        val y = cal.get(Calendar.YEAR)
        val today = dayNumber(y, cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
        val out = ArrayList<UpcomingBirthday>()
        for (e in entries) {
            var year = y
            var (month, day) = celebrated(e, year)
            var diff = dayNumber(year, month, day) - today
            if (diff < 0) {
                year = y + 1
                val next = celebrated(e, year)
                month = next.first; day = next.second
                diff = dayNumber(year, month, day) - today
            }
            if (diff > days) continue
            val age = e.year?.let { year - it }?.takeIf { it > 0 }
            out += UpcomingBirthday(e.name, year, month, day, diff.toInt(), age)
        }
        return out.sortedWith(compareBy<UpcomingBirthday>({ it.daysUntil }, { it.name.lowercase(Locale.getDefault()) }))
    }

    /** 29 lutego w roku nieprzestępnym obchodzimy 28 lutego. */
    private fun celebrated(e: BirthdayEntry, year: Int): Pair<Int, Int> =
        if (e.month == 2 && e.day == 29 && !isLeap(year)) Pair(2, 28) else Pair(e.month, e.day)

    /** „12. urodziny” albo „urodziny” (po angielsku „12th birthday” / „birthday”). */
    fun label(context: Context, b: UpcomingBirthday): String {
        val age = b.age ?: return context.getString(R.string.birthday_label)
        return context.getString(R.string.birthday_label_age, ordinal(context, age))
    }

    private fun ordinal(context: Context, n: Int): String {
        if (context.resources.configuration.locale.language != "en") return n.toString()
        val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$n$suffix"
    }

    /** „1 rok”, „2 lata”, „5 lat”, „12 lat”, „22 lata” – odmiana z zasobów (plurals). */
    fun yearsWord(context: Context, n: Int): String = context.resources.getQuantityString(R.plurals.birthday_years, n)

    /** Pełny tekst jednej osoby, bez ikony tortu (rysowanej obok). */
    fun text(context: Context, b: UpcomingBirthday): String = when {
        b.today && b.age != null -> context.getString(R.string.birthday_today_age, b.name, b.age, yearsWord(context, b.age))
        b.today -> context.getString(R.string.birthday_today, b.name)
        b.daysUntil == 1 -> context.getString(R.string.birthday_tomorrow, b.name, label(context, b))
        else -> context.getString(R.string.birthday_in_days, b.name, label(context, b), b.daysUntil)
    }

    /** Skrót do nagłówków: „Michalina · za 5 dni”. */
    fun shortText(context: Context, b: UpcomingBirthday): String = when (b.daysUntil) {
        0 -> context.getString(R.string.birthday_short_today, b.name)
        1 -> context.getString(R.string.birthday_short_tomorrow, b.name)
        else -> context.getString(R.string.birthday_short_days, b.name, b.daysUntil)
    }

    /** Kiedy: „dziś”, „jutro”, „za 5 dni”. */
    fun whenText(context: Context, b: UpcomingBirthday): String = when (b.daysUntil) {
        0 -> context.getString(R.string.birthday_when_today)
        1 -> context.getString(R.string.birthday_when_tomorrow)
        else -> context.getString(R.string.birthday_when_days, b.daysUntil)
    }

    /** Kafelek: pierwsza osoba i „ +1”, „ +2” za resztą. null = nie ma czego pokazać. */
    fun badge(context: Context, list: List<UpcomingBirthday>): BirthdayBadge? {
        val first = list.firstOrNull() ?: return null
        val more = if (list.size > 1) context.getString(R.string.birthday_more, list.size - 1) else ""
        return BirthdayBadge(text(context, first) + more, shortText(context, first) + more, first.today, list)
    }

    /** Wiersz listy w oknie: „Michalina — 2 stycznia · 12. urodziny · za 5 dni”. */
    fun listLine(context: Context, b: UpcomingBirthday): String {
        val cal = Calendar.getInstance()
        cal.clear()
        cal.set(b.year, b.month - 1, b.day)
        val date = java.text.SimpleDateFormat("d MMMM", context.resources.configuration.locale).format(cal.time)
        return context.getString(R.string.birthday_list_line, b.name, date, label(context, b), whenText(context, b))
    }
}

/** Odczyt urodzin z kontaktów urządzenia (konto Google zsynchronizowane w systemie). */
object BirthdayReader {
    /** Testy: lista zamiast prawdziwych kontaktów (null = prawdziwe kontakty). */
    @Volatile internal var testEntries: List<BirthdayEntry>? = null
    /** Testy: wymuszony stan uprawnienia (null = prawdziwy). */
    @Volatile internal var testPermission: Boolean? = null

    fun hasPermission(c: Context): Boolean {
        testPermission?.let { return it }
        return Build.VERSION.SDK_INT < 23 ||
            c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }

    /** Czy funkcja może działać: włączona i z dostępem do kontaktów (albo z listą testową). */
    fun available(c: Context, prefs: Prefs): Boolean =
        prefs.birthdaysEnabled && (testEntries != null || hasPermission(c))

    /** Wywoływać poza wątkiem UI. Nie zapisuje niczego; do dziennika trafiają tylko liczby. */
    fun read(c: Context): BirthdayRead {
        testEntries?.let { return BirthdayRead(it, 0) }
        if (!hasPermission(c)) return BirthdayRead(emptyList(), 0)
        val resolver = c.contentResolver
        class Row(val contact: Long, val fallback: String, val entry: BirthdayEntry)
        val rows = ArrayList<Row>()
        var skipped = 0
        try {
            resolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Event.START_DATE,
                    ContactsContract.Data.DISPLAY_NAME),
                "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?",
                arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString()),
                null
            )?.use { cur ->
                while (cur.moveToNext()) {
                    val entry = Birthdays.parse(cur.getString(1))
                    if (entry == null) { skipped++; continue }
                    val first = (cur.getString(2) ?: "").trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                    rows += Row(cur.getLong(0), first, entry)
                }
            }
        } catch (e: Exception) {
            Diag.log("Urodziny – odczyt kontaktów nieudany: ${e.javaClass.simpleName}")
            return BirthdayRead(emptyList(), 0)
        }
        val given = HashMap<Long, String>()
        if (rows.isNotEmpty()) {
            val ids = rows.map { it.contact }.distinct()
            try {
                // Porcje po 200, żeby nie przekroczyć limitu parametrów SQLite.
                for (part in ids.chunked(200)) {
                    resolver.query(
                        ContactsContract.Data.CONTENT_URI,
                        arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME),
                        "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.Data.CONTACT_ID} IN (${part.joinToString(",") { "?" }})",
                        arrayOf(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE) + part.map { it.toString() },
                        null
                    )?.use { cur ->
                        while (cur.moveToNext()) {
                            val name = (cur.getString(1) ?: "").trim()
                            if (name.isNotEmpty() && !given.containsKey(cur.getLong(0))) given[cur.getLong(0)] = name
                        }
                    }
                }
            } catch (e: Exception) {
                Diag.log("Urodziny – odczyt imion nieudany: ${e.javaClass.simpleName}")
            }
        }
        val seen = HashSet<String>()
        val out = ArrayList<BirthdayEntry>()
        for (row in rows) {
            val name = given[row.contact] ?: row.fallback
            if (name.isEmpty()) continue
            // Ten sam kontakt z kilku kont (np. Google i telefon) liczy się raz.
            val key = "${name.lowercase(Locale.ROOT)}|${row.entry.month}|${row.entry.day}"
            val withYear = out.indexOfFirst { "${it.name.lowercase(Locale.ROOT)}|${it.month}|${it.day}" == key }
            if (!seen.add(key)) {
                if (withYear >= 0 && out[withYear].year == null && row.entry.year != null) out[withYear] = row.entry.copy(name = name)
                continue
            }
            out += row.entry.copy(name = name)
        }
        return BirthdayRead(out, skipped)
    }

    /** Do dziennika trafiają tylko liczby, bez imion i dat. */
    fun logResult(read: BirthdayRead) {
        Diag.log("Urodziny: wczytano ${read.entries.size}")
        if (read.skipped > 0) Diag.log("Urodziny: pominięto ${read.skipped} ${datesWord(read.skipped)} w nieznanym formacie")
    }

    private fun datesWord(n: Int) = when {
        n == 1 -> "datę"
        n % 10 in 2..4 && n % 100 !in 12..14 -> "daty"
        else -> "dat"
    }
}
