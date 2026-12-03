package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.view.View
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/** Tło: czarne, jednolite, gradient lub obraz z maską (przyciemnienie, ciemniejszy dół, rozmycie). */
class BackgroundView(context: Context) : View(context) {

    private var mode = "gradient"
    private var c1 = 0xFF13284A.toInt()
    private var c2 = 0xFF070D1C.toInt()
    private var dir = "vertical"
    private var fit = "crop"
    private var imgDim = 40
    private var imgGrad = true
    private var blur = 0
    private var ver = 0L
    private var sunrise = 0L
    private var sunset = 0L
    private var dayIntensity = 65
    private var dayMinute = Long.MIN_VALUE

    private var bmp: Bitmap? = null
    private var loadedKey = ""
    private var shader: Shader? = null
    private var maskShader: Shader? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pMask = Paint()
    private val dst = RectF()

    fun configure(p: Prefs, weather: WeatherData? = null) {
        mode = p.bgMode
        c1 = p.bgColor1
        c2 = p.bgColor2
        dir = p.bgDir
        fit = p.bgFit
        imgDim = p.bgImageDim
        imgGrad = p.bgImageGradient
        blur = p.bgImageBlur
        ver = p.bgImageVer
        dayIntensity = p.dayIntensity
        sunrise = weather?.sunrise ?: sunrise
        sunset = weather?.sunset ?: sunset
        dayMinute = Long.MIN_VALUE
        shader = null
        maskShader = null
        if (mode == "image") ensureImage() else freeImage()
        invalidate()
    }

    fun setWeather(weather: WeatherData?) {
        sunrise = weather?.sunrise ?: 0L
        sunset = weather?.sunset ?: 0L
        dayMinute = Long.MIN_VALUE
        if (mode == "daycycle") invalidate()
    }

    private fun freeImage() {
        bmp?.recycle()
        bmp = null
        loadedKey = ""
    }

    private fun ensureImage() {
        val key = "$ver|$blur"
        if (key == loadedKey && bmp != null) return
        freeImage()
        val f = imageFile(context)
        if (!f.exists()) return
        try {
            val o = BitmapFactory.Options()
            o.inPreferredConfig = Bitmap.Config.ARGB_8888
            var b = BitmapFactory.decodeFile(f.absolutePath, o) ?: return
            if (blur > 0) {
                val factor = 1f + blur * 0.5f
                val w = max(8, (b.width / factor).toInt())
                val h = max(8, (b.height / factor).toInt())
                val small = Bitmap.createScaledBitmap(b, w, h, true)
                if (small != b) b.recycle()
                b = boxBlur(boxBlur(small, 2), 2)
            }
            bmp = b
            loadedKey = key
        } catch (e: Throwable) {
            Diag.log("Tło – wczytanie obrazu: ${e.message}")
            freeImage()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shader = null
        maskShader = null
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        when (mode) {
            "black" -> c.drawColor(Color.BLACK)
            "solid" -> c.drawColor(c1)
            "image" -> {
                val b = bmp
                if (b == null) drawGradient(c, w, h) else drawImage(c, b, w, h)
            }
            "daycycle" -> drawDayCycle(c, w, h)
            else -> drawGradient(c, w, h)
        }
    }

    private fun drawDayCycle(c: Canvas, w: Float, h: Float) {
        val minute = System.currentTimeMillis() / 60_000L
        if (shader == null || minute != dayMinute) {
            dayMinute = minute
            val q = DayCycle.colours(System.currentTimeMillis(), sunrise, sunset, dayIntensity)
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(q.top, q.middle, Color.BLACK),
                floatArrayOf(0f, 0.42f, 0.75f),
                Shader.TileMode.CLAMP
            )
        }
        paint.shader = shader
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        postInvalidateDelayed(60_000L)
    }

    private fun drawGradient(c: Canvas, w: Float, h: Float) {
        if (shader == null) {
            shader = when (dir) {
                "horizontal" -> LinearGradient(0f, 0f, w, 0f, c1, c2, Shader.TileMode.CLAMP)
                "diagonal" -> LinearGradient(0f, 0f, w, h, c1, c2, Shader.TileMode.CLAMP)
                "radial" -> RadialGradient(w / 2f, h / 2f, max(w, h) * 0.7f, c1, c2, Shader.TileMode.CLAMP)
                else -> LinearGradient(0f, 0f, 0f, h, c1, c2, Shader.TileMode.CLAMP)
            }
        }
        paint.shader = shader
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    private fun drawImage(c: Canvas, b: Bitmap, w: Float, h: Float) {
        c.drawColor(Color.BLACK)
        val bw = b.width.toFloat()
        val bh = b.height.toFloat()
        when (fit) {
            "stretch" -> dst.set(0f, 0f, w, h)
            "fit" -> {
                val s = min(w / bw, h / bh)
                val dw = bw * s; val dh = bh * s
                dst.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
            }
            else -> {
                val s = max(w / bw, h / bh)
                val dw = bw * s; val dh = bh * s
                dst.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
            }
        }
        c.drawBitmap(b, null, dst, paint)
        if (imgDim > 0) c.drawColor(Color.argb(imgDim * 255 / 100, 0, 0, 0))
        if (imgGrad) {
            if (maskShader == null) {
                maskShader = LinearGradient(0f, h * 0.45f, 0f, h, 0x00000000, 0xA0000000.toInt(), Shader.TileMode.CLAMP)
            }
            pMask.shader = maskShader
            c.drawRect(0f, h * 0.45f, w, h, pMask)
        }
    }

    companion object {
        fun imageFile(c: Context) = File(c.filesDir, "background.jpg")

        /** Kopiuje obraz do aplikacji, zmniejszając go do max 1920 px. Wywoływać poza wątkiem UI. */
        fun importImage(c: Context, uri: Uri): Boolean {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1920) sample *= 2
                val o = BitmapFactory.Options().apply { inSampleSize = sample }
                val src = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return false
                val longest = max(src.width, src.height)
                val out = if (longest > 1920) {
                    val s = 1920f / longest
                    Bitmap.createScaledBitmap(src, (src.width * s).toInt(), (src.height * s).toInt(), true)
                } else src
                val tmp = File(c.filesDir, "background.tmp")
                FileOutputStream(tmp).use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                if (out != src) out.recycle()
                src.recycle()
                val target = imageFile(c)
                if (target.exists()) target.delete()
                tmp.renameTo(target)
            } catch (e: Throwable) {
                Diag.log("Tło – import obrazu: ${e.message}")
                false
            }
        }

        private fun boxBlur(src: Bitmap, r: Int): Bitmap {
            val w = src.width
            val h = src.height
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            val tmp = IntArray(w * h)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var rs = 0; var gs = 0; var bs = 0; var n = 0
                    for (k in -r..r) {
                        val xx = (x + k).coerceIn(0, w - 1)
                        val p = px[row + xx]
                        rs += (p shr 16) and 0xFF; gs += (p shr 8) and 0xFF; bs += p and 0xFF; n++
                    }
                    tmp[row + x] = (0xFF shl 24) or ((rs / n) shl 16) or ((gs / n) shl 8) or (bs / n)
                }
            }
            for (x in 0 until w) {
                for (y in 0 until h) {
                    var rs = 0; var gs = 0; var bs = 0; var n = 0
                    for (k in -r..r) {
                        val yy = (y + k).coerceIn(0, h - 1)
                        val p = tmp[yy * w + x]
                        rs += (p shr 16) and 0xFF; gs += (p shr 8) and 0xFF; bs += p and 0xFF; n++
                    }
                    px[y * w + x] = (0xFF shl 24) or ((rs / n) shl 16) or ((gs / n) shl 8) or (bs / n)
                }
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(px, 0, w, 0, 0, w, h)
            src.recycle()
            return out
        }
    }
}
