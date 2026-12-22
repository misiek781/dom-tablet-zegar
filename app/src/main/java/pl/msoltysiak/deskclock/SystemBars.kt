@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/** Paski systemowe (stanu i nawigacji) ekranu zegara i edytora układu. */
object SystemBars {
    /** true = paski stale widoczne, a treść mieści się między nimi; false = pełny ekran (immersive). */
    fun apply(window: Window, visible: Boolean) {
        // Motyw ClockTheme sam włącza pełny ekran, więc przy widocznych paskach trzeba zdjąć tę flagę.
        if (visible) window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        else window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)

        if (Build.VERSION.SDK_INT >= 30) {
            val bars = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            window.setDecorFitsSystemWindows(visible)
            window.insetsController?.let {
                if (visible) it.show(bars) else {
                    it.hide(bars)
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        } else {
            window.decorView.systemUiVisibility = if (visible) View.SYSTEM_UI_FLAG_VISIBLE else
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN
        }
    }
}
