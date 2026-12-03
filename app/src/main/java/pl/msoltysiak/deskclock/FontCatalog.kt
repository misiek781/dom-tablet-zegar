package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Typeface
import java.util.concurrent.ConcurrentHashMap

/** Jeden globalny font dla wszystkich elementów. Fonty STIX są dołączone na licencji SIL OFL 1.1. */
object FontCatalog {
    const val CURRENT = "deskclock_thin"

    private val cache = ConcurrentHashMap<String, Typeface>()

    fun resolve(context: Context, key: String): Typeface = cache[key] ?: create(context, key).also { cache[key] = it }

    private fun create(context: Context, key: String): Typeface = try {
        when (key) {
            CURRENT -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            "system_light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "system_regular" -> Typeface.create("sans-serif", Typeface.NORMAL)
            "system_medium" -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            "system_condensed" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            "system_serif" -> Typeface.create("serif", Typeface.NORMAL)
            "system_mono" -> Typeface.create("monospace", Typeface.NORMAL)
            "stix_regular" -> Typeface.createFromAsset(context.assets, "fonts/STIXGeneral.ttf")
            "stix_bold" -> Typeface.createFromAsset(context.assets, "fonts/STIXGeneral-Bold.ttf")
            "stix_italic" -> Typeface.createFromAsset(context.assets, "fonts/STIXGeneral-Italic.ttf")
            else -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
        }
    } catch (_: Exception) {
        Typeface.create("sans-serif", Typeface.NORMAL)
    }
}
