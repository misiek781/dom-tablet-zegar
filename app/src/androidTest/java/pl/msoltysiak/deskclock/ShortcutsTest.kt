@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Pasek skrótów i widoczność pasków systemowych na prawdziwym ekranie zegara i edytora. */
class ShortcutsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val sp = Prefs(context).sp
    private val keys = listOf("show_system_bars", "shortcuts_enabled", "launcher_mode", "shortcut_1")
    private var activity: Activity? = null

    @Before
    fun przygotuj() {
        // Bez okna instrukcji, które zasłoniłoby zegar.
        sp.edit().putInt("documents_version_seen", BuildConfig.VERSION_CODE).commit()
        wyczysc()
    }

    @After
    fun posprzataj() {
        zamknij()
        wyczysc()
    }

    @Test
    fun listaMaAplikacjeZSzufladyBezZegara() {
        val apps = Shortcuts.installedApps(context)
        assertTrue("pusta lista aplikacji", apps.isNotEmpty())
        assertFalse(apps.any { it.packageName == context.packageName })
        assertTrue(apps.all { it.label.isNotBlank() && it.icon != null })
    }

    @Test
    fun brakAplikacjiNieWywracaZegara() {
        var launched = true
        instrumentation.runOnMainSync { launched = Shortcuts.launch(context, "pl.nie.ma.takiej.aplikacji") }
        assertFalse(launched)
    }

    @Test
    fun paskiSystemoweDomyslnieWidoczneIWylaczalne() {
        for (screen in listOf(MainActivity::class.java, LayoutEditorActivity::class.java)) {
            uruchom(screen)
            czekaj("$screen: paski powinny być widoczne") { barsAre(visible = true) }
            zamknij()
            sp.edit().putBoolean("show_system_bars", false).commit()
            uruchom(screen)
            czekaj("$screen: paski powinny być ukryte") { barsAre(visible = false) }
            zamknij()
            sp.edit().remove("show_system_bars").commit()
        }
    }

    @Test
    fun przyciskiPaskaZaleznieOdUstawien() {
        assertEquals("domyślnie tylko Pulpit", 1, przyciski())
        sp.edit().putString("shortcut_1", "pl.nie.ma.takiej.aplikacji").commit()
        assertEquals("Pulpit i skrót", 2, przyciski())
        sp.edit().putBoolean("launcher_mode", true).commit()
        assertEquals("launcher: bez Pulpitu", 1, przyciski())
        sp.edit().putBoolean("shortcuts_enabled", false).commit()
        assertEquals("pasek wyłączony", 0, przyciski())
    }

    private fun przyciski(): Int {
        uruchom(MainActivity::class.java)
        var count = -1
        instrumentation.runOnMainSync {
            val bar = find(activity!!.window.decorView)!!
            count = if (bar.visibility == View.VISIBLE && bar.height > 0) bar.childCount else 0
        }
        zamknij()
        return count
    }

    private fun find(view: View): ShortcutBar? {
        if (view is ShortcutBar) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
        return null
    }

    /** Oba paski (stanu i nawigacji) muszą być w tym samym, oczekiwanym stanie. */
    private fun barsAre(visible: Boolean): Boolean {
        val window = activity!!.window
        val fullscreen = window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0
        if (fullscreen == visible) return false
        return if (Build.VERSION.SDK_INT >= 30) {
            val insets = window.decorView.rootWindowInsets ?: return false
            insets.isVisible(WindowInsets.Type.statusBars()) == visible &&
                insets.isVisible(WindowInsets.Type.navigationBars()) == visible
        } else {
            (window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0) == visible
        }
    }

    private fun barsState(): String {
        val window = activity?.window ?: return "brak okna"
        val flags = "flagi=0x${Integer.toHexString(window.attributes.flags)}"
        if (Build.VERSION.SDK_INT < 30) return "$flags, systemUi=${window.decorView.systemUiVisibility}"
        val insets = window.decorView.rootWindowInsets ?: return "$flags, brak insets"
        return "$flags, stan=${insets.isVisible(WindowInsets.Type.statusBars())}/${insets.getInsets(WindowInsets.Type.statusBars())}" +
            ", nawigacja=${insets.isVisible(WindowInsets.Type.navigationBars())}/${insets.getInsets(WindowInsets.Type.navigationBars())}"
    }

    private fun uruchom(screen: Class<out Activity>) {
        activity = instrumentation.startActivitySync(Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        czekaj("$screen: brak rozmiaru okna") { activity!!.window.decorView.height > 0 }
    }

    private fun zamknij() {
        val current = activity ?: return
        activity = null
        instrumentation.runOnMainSync { current.finish() }
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (!current.isDestroyed && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
    }

    private fun czekaj(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var ok = false
        while (!ok && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { ok = condition() }
            if (!ok) SystemClock.sleep(100)
        }
        assertTrue("$message; ${barsState()}", ok)
    }

    private fun wyczysc() {
        val edit = sp.edit()
        keys.forEach { edit.remove(it) }
        edit.commit()
    }
}
