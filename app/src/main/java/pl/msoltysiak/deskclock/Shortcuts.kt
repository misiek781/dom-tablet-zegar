@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.provider.AlarmClock
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.text.Collator

/** Aplikacja z ikoną w szufladzie. */
class LaunchableApp(val packageName: String, val label: String, val icon: Drawable?)

/**
 * Skróty do innych aplikacji. Listę aplikacji udostępnia wpis <queries> MAIN/LAUNCHER w manifeście,
 * bez żadnego dodatkowego uprawnienia.
 */
object Shortcuts {
    const val COUNT = 4
    const val HUE = "com.philips.lighting.hue2"
    const val SMARTTHINGS = "com.samsung.android.oneconnect"
    /** Domyślne skróty paska Panoramy, w tej kolejności (sloty 1 i 2). */
    val DEFAULTS = listOf(HUE, SMARTTHINGS)

    /**
     * true = użytkownik nigdy nie ustawiał slotów: nie ma żadnego klucza shortcut_1..4. „Usuń” w ustawieniach
     * zapisuje pusty tekst, więc celowo wyczyszczony slot ma klucz i nie jest „nieustawiony”.
     */
    fun neverSet(prefs: Prefs): Boolean = (1..COUNT).none { prefs.sp.contains("shortcut_$it") }

    /**
     * Wpisuje zainstalowane aplikacje z [DEFAULTS] do kolejnych slotów, ale tylko gdy sloty nigdy nie były
     * ustawiane. Gdy żadnej z nich nie ma, nic nie zapisuje (sprawdzi ponownie przy następnym starcie).
     * Zwraca wpisane pakiety.
     */
    fun applyDefaults(prefs: Prefs, installed: (String) -> Boolean): List<String> {
        if (!neverSet(prefs)) return emptyList()
        val found = DEFAULTS.filter(installed).take(COUNT)
        if (found.isEmpty()) return emptyList()
        val edit = prefs.sp.edit()
        found.forEachIndexed { i, packageName -> edit.putString("shortcut_${i + 1}", packageName) }
        edit.apply()
        return found
    }

    /** Aplikacja z ikoną w szufladzie; widoczna dzięki <queries> MAIN/LAUNCHER, bez uprawnień. */
    fun isInstalled(context: Context, packageName: String): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(packageName) != null
    } catch (_: Exception) {
        false
    }

    /** Aplikacje z szuflady, alfabetycznie, bez samego zegara. Wywoływać poza wątkiem UI. */
    fun installedApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val collator = Collator.getInstance()
        return pm.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val icon = try { info.loadIcon(pm) } catch (_: Exception) { null }
                LaunchableApp(info.activityInfo.packageName, info.loadLabel(pm).toString(), icon)
            }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /** Nazwa aplikacji albo null, gdy nie jest zainstalowana. */
    fun label(context: Context, packageName: String): String? = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) {
        null
    }

    fun icon(context: Context, packageName: String): Drawable? = try {
        context.packageManager.getApplicationIcon(packageName)
    } catch (_: Exception) {
        null
    }

    /** Uruchamia aplikację. false = nie ma jej albo jest wyłączona; użytkownik widzi wtedy komunikat. */
    fun launch(context: Context, packageName: String): Boolean =
        start(context, context.packageManager.getLaunchIntentForPackage(packageName), R.string.shortcut_missing)

    /** Przechodzi do ekranu startowego tabletu. */
    fun goHome(context: Context): Boolean =
        start(context, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), R.string.shortcut_home_failed)

    /** Ikona i nazwa do paska; odinstalowana aplikacja dostaje ikonę zastępczą i nazwę pakietu. */
    fun button(context: Context, packageName: String): Pair<Drawable, String> = Pair(
        icon(context, packageName) ?: context.resources.getDrawable(android.R.drawable.sym_def_app_icon),
        label(context, packageName) ?: packageName
    )

    /**
     * Lista budzików w aplikacji zegara. Część zegarów wymaga do tego uprawnienia, którego DeskClock
     * celowo nie ma; wtedy otwierana jest sama aplikacja zegara.
     */
    fun openAlarms(context: Context) {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Diag.log("Budzik: ${e.javaClass.simpleName}: ${e.message}")
            val pm = context.packageManager
            val app = pm.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), 0)
                .firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
            start(context, app, R.string.alarm_missing)
        }
    }

    private fun start(context: Context, intent: Intent?, error: Int): Boolean {
        try {
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            }
        } catch (e: Exception) {
            Diag.log("Skrót: ${e.javaClass.simpleName}: ${e.message}")
        }
        Toast.makeText(context, error, Toast.LENGTH_LONG).show()
        return false
    }
}

/** Mały rząd ikon na dole ekranu: „Pulpit” i skróty wybrane w ustawieniach. */
class ShortcutBar(context: Context) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
    }

    fun configure(prefs: Prefs) {
        removeAllViews()
        visibility = if (isShown(prefs)) View.VISIBLE else View.GONE
        if (!isShown(prefs)) return
        if (!prefs.launcherMode) {
            addButton(context.resources.getDrawable(R.drawable.ic_shortcut_desktop), context.getString(R.string.shortcut_home)) {
                Shortcuts.goHome(context)
            }
        }
        for (packageName in prefs.shortcuts) {
            if (packageName.isBlank()) continue
            // Odinstalowana aplikacja zostaje na pasku; dotknięcie wyjaśnia, co się stało.
            val (icon, label) = Shortcuts.button(context, packageName)
            addButton(icon, label) {
                Shortcuts.launch(context, packageName)
            }
        }
    }

    private fun addButton(icon: Drawable, label: String, action: () -> Unit) {
        val pad = dp(context, 6)
        addView(ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = label
            setPadding(pad, pad, pad, pad)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x33FFFFFF))
            }
            setOnClickListener { action() }
        }, LayoutParams(dp(context, 60), LayoutParams.MATCH_PARENT))
    }

    companion object {
        private const val HEIGHT_DP = 44

        /** Pusty pasek (tryb launchera bez skrótów) nie zajmuje miejsca. */
        private fun isShown(prefs: Prefs) =
            prefs.shortcutsEnabled && (!prefs.launcherMode || prefs.shortcuts.any { it.isNotBlank() })

        /** Wysokość zabierana tarczy zegara, żeby pasek nie zasłaniał jej pól; 0 = bez paska. */
        fun reservedHeight(context: Context, prefs: Prefs): Int = if (isShown(prefs)) dp(context, HEIGHT_DP) else 0

        private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()
    }
}
