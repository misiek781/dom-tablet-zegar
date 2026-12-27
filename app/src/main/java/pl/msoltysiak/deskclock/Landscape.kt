package pl.msoltysiak.deskclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Tło „Krajobraz”. Góry, las i jezioro powstają raz, przy zmianie rozmiaru lub pory. Cała scena jest składana
 * do drugiej bitmapy raz na minutę, a zwykłe klatki tylko ją kopiują.
 * Współrzędne są podane dla ekranu 1340×800 i skalowane.
 */
class Landscape {
    private var land: Bitmap? = null
    private var landPhase: SkyPhase? = null
    private var scene: Bitmap? = null
    private var sceneKey = ""

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    fun draw(canvas: Canvas, w: Int, h: Int, now: Long, sunrise: Long, sunset: Long) {
        if (w <= 0 || h <= 0) return
        val key = "$w|$h|${now / 60_000L}|$sunrise|$sunset"
        var bitmap = scene
        if (bitmap == null || key != sceneKey) {
            if (bitmap == null || bitmap.width != w || bitmap.height != h) {
                release()
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                scene = bitmap
            }
            compose(Canvas(bitmap!!), w, h, SkyModel.at(now, sunrise, sunset))
            sceneKey = key
        }
        canvas.drawBitmap(bitmap, 0f, 0f, null)
    }

    /** Bez recycle(): bitmapa może być jeszcze rysowana przez wątek renderowania. */
    fun release() {
        land = null
        landPhase = null
        scene = null
        sceneKey = ""
    }

    private fun compose(c: Canvas, w: Int, h: Int, sky: SkyState) {
        val sx = w / DESIGN_W
        val sy = h / DESIGN_H
        val s = min(sx, sy)
        val phase = sky.phase
        val shore = SHORE * sy

        paint.shader = LinearGradient(0f, 0f, 0f, shore, intArrayOf(phase.skyTop, phase.skyMiddle, phase.skyBottom),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null

        if (phase.stars > 0f) drawStars(c, sx, sy, s, phase.stars)

        val disc: Int
        val glow: Int
        val radius: Float
        when {
            !sky.isSun -> { disc = 0xF2ECDD; glow = 0xC9D6F0; radius = 24f }
            sky.lowSun -> { disc = 0xFFC27A; glow = 0xFF9E5E; radius = 32f }
            else -> { disc = 0xFFF1C4; glow = 0xFFE7A8; radius = 32f }
        }
        val x = sky.x * sx
        val y = sky.y * sy
        val glowRadius = GLOW * s
        paint.shader = RadialGradient(x, y, glowRadius,
            intArrayOf(argb(0.55f, glow), argb(0.20f, glow), argb(0f, glow)), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, glowRadius, paint)
        paint.shader = null
        paint.color = argb(1f, disc)
        c.drawCircle(x, y, radius * s, paint)

        var ground = land
        if (ground == null || landPhase != phase) {
            ground = buildLand(w, h, phase)
            land = ground
            landPhase = phase
        }
        c.drawBitmap(ground, 0f, 0f, null)
        drawGlints(c, x, sx, sy, s, glow, if (phase == SkyPhase.DAY) 0.45f else 0.6f)
    }

    private fun drawStars(c: Canvas, sx: Float, sy: Float, s: Float, opacity: Float) {
        val random = Random(7)
        repeat(130) {
            val x = random.nextFloat() * DESIGN_W
            val y = random.nextFloat() * 400f
            val r = 0.6f + random.nextFloat() * random.nextFloat() * 1.5f
            // Ku horyzontowi gwiazdy bledną.
            val alpha = (0.35f + 0.65f * random.nextFloat()) * (1f - y / 520f) * opacity
            paint.color = argb(alpha, 0xFFFFFF)
            c.drawCircle(x * sx, y * sy, max(0.7f, r * s), paint)
        }
    }

    /** Dziewięć poziomych kresek na wodzie, coraz szerszych i bledszych bliżej dołu ekranu. */
    private fun drawGlints(c: Canvas, x: Float, sx: Float, sy: Float, s: Float, color: Int, strength: Float) {
        val half = floatArrayOf(16f, 30f, 22f, 42f, 30f, 54f, 38f, 62f, 44f)
        val offset = floatArrayOf(0f, 5f, -7f, 4f, -10f, 8f, -4f, 10f, -8f)
        val thickness = max(1f, 2f * s)
        for (i in half.indices) {
            val y = (SHORE + 12f + i * 12f + i * i * 0.9f) * sy
            paint.color = argb(strength * (1f - i / 11f), color)
            val centre = x + offset[i] * sx
            c.drawRoundRect(RectF(centre - half[i] * sx, y, centre + half[i] * sx, y + thickness), thickness, thickness, paint)
        }
    }

    /** Góry, las i jezioro z odbiciem; niebo zostaje przezroczyste. */
    private fun buildLand(w: Int, h: Int, phase: SkyPhase): Bitmap {
        val sx = w / DESIGN_W
        val sy = h / DESIGN_H
        val shore = SHORE * sy

        val hills = Bitmap.createBitmap(w, max(1, shore.toInt()), Bitmap.Config.ARGB_8888)
        val hc = Canvas(hills)
        paint.color = phase.farMountains
        hc.drawPath(ridge(FAR, sx, sy), paint)
        paint.color = phase.nearMountains
        hc.drawPath(ridge(NEAR, sx, sy), paint)
        paint.color = phase.forest
        hc.drawPath(forest(sx, sy), paint)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(hills, 0f, 0f, null)
        paint.color = 0xFF000000.toInt()
        paint.shader = LinearGradient(0f, shore, 0f, h.toFloat(), phase.lakeTop, phase.lakeBottom, Shader.TileMode.CLAMP)
        val top = hills.height.toFloat()
        c.drawRect(0f, top, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.alpha = (255 * REFLECTION).toInt()
        c.drawBitmap(hills, Matrix().apply { setScale(1f, -1f); postTranslate(0f, top * 2f) }, paint)
        paint.alpha = 255
        hills.recycle()
        return out
    }

    private fun ridge(points: FloatArray, sx: Float, sy: Float) = Path().apply {
        moveTo(0f, SHORE * sy)
        for (i in points.indices step 2) lineTo(points[i] * sx, points[i + 1] * sy)
        lineTo(DESIGN_W * sx, SHORE * sy)
        close()
    }

    /** Świerki z trzech trójkątów; na środku brzegu niższe, żeby odsłonić jezioro i góry. */
    private fun forest(sx: Float, sy: Float) = Path().apply {
        val random = Random(21)
        addRect(0f, (SHORE - 5f) * sy, DESIGN_W * sx, SHORE * sy, Path.Direction.CW)
        var x = -6f
        while (x < DESIGN_W + 12f) {
            // 0 na środku (520–820 px), 1 od 160 px dalej.
            val side = ((abs(x - 670f) - 150f) / 160f).coerceIn(0f, 1f)
            val height = 24f + (11f + 23f * side) * random.nextFloat()
            val width = height * (0.40f + 0.10f * random.nextFloat())
            for (tier in 0..2) {
                val apex = SHORE - height * (1f - tier * 0.24f)
                val base = SHORE - height * (0.52f - tier * 0.26f)
                val half = width / 2f * (0.52f + tier * 0.24f)
                moveTo(x * sx, apex * sy)
                lineTo((x + half) * sx, base * sy)
                lineTo((x - half) * sx, base * sy)
                close()
            }
            x += width * (0.45f + 0.70f * random.nextFloat())
        }
    }

    private fun argb(alpha: Float, rgb: Int) = ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24) or (rgb and 0xFFFFFF)

    private companion object {
        const val DESIGN_W = 1340f
        const val DESIGN_H = 800f
        const val SHORE = 562f
        const val GLOW = 160f
        const val REFLECTION = 0.26f

        /** Dalsze pasmo; niższe przy krawędziach, gdzie wschodzi i zachodzi słońce. */
        val FAR = floatArrayOf(0f, 372f, 58f, 398f, 120f, 384f, 190f, 410f, 262f, 392f, 318f, 402f, 392f, 346f, 428f, 360f,
            500f, 306f, 540f, 336f, 574f, 322f, 640f, 372f, 700f, 344f, 742f, 358f, 822f, 300f, 868f, 338f, 900f, 326f,
            968f, 380f, 1030f, 356f, 1090f, 398f, 1156f, 386f, 1210f, 410f, 1276f, 376f, 1340f, 394f)
        val NEAR = floatArrayOf(0f, 438f, 70f, 462f, 142f, 436f, 210f, 470f, 290f, 444f, 356f, 474f, 430f, 440f, 486f, 458f,
            560f, 428f, 632f, 476f, 706f, 486f, 780f, 456f, 838f, 468f, 920f, 420f, 984f, 456f, 1036f, 442f, 1110f, 478f,
            1188f, 440f, 1262f, 466f, 1340f, 426f)
    }
}
