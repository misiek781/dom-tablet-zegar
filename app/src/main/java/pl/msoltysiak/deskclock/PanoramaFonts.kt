package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat

/** Czcionki stylu Panorama (SIL OFL). Statyczne odmiany, bo Android 6 nie obsługuje czcionek zmiennych. */
object PanoramaFonts {
    private var light: Typeface? = null
    private var text: Typeface? = null

    fun light(context: Context): Typeface = light ?: load(context, R.font.space_grotesk_light, "sans-serif-light").also { light = it }
    fun text(context: Context): Typeface = text ?: load(context, R.font.inter_regular, "sans-serif").also { text = it }

    private fun load(context: Context, id: Int, fallback: String): Typeface = try {
        ResourcesCompat.getFont(context.applicationContext, id)
    } catch (e: Exception) {
        Diag.log("Panorama – czcionka: ${e.message}")
        null
    } ?: Typeface.create(fallback, Typeface.NORMAL)
}
