package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class Fx(val key: String, val front: Boolean) {
    RAIN("rain", true), SNOW("snow", true), STORM("storm", true),
    CLOUDS("clouds", false), SUN("sun", false), FOG("fog", false), STARS("stars", false);

    companion object {
        fun byKey(k: String?) = values().firstOrNull { it.key == k }
    }
}

/**
 * Warstwa efektów. Dwie instancje:
 *  - tylna (za cyframi): chmury, słońce, mgła, gwiazdy,
 *  - przednia (na "szybie"): deszcz, śnieg, błyski burzy.
 * Stała pula cząstek (bez alokacji w trakcie rysowania), limit klatek i automatyczne obniżanie jakości.
 */
class EffectsView(context: Context, private val front: Boolean) : View(context) {

    private val rnd = Random(System.nanoTime())
    private var fx: Set<Fx> = emptySet()
    private var strength = 1f
    private var intensity = 1f
    private var cover = 50
    var dim = 1f
    var allowFlash = true

    private var running = false
    private var lastNs = 0L
    private var t = 0f
    private val frameMs = 33L

    // auto-degradacja
    private var quality = 1f
    private var frameEma = 33f
    private var perfTimer = 0f
    private var goodTime = 0f

    private var builtW = 0
    private var builtH = 0

    fun setConfig(newFx: Set<Fx>, strength: Float, intensity: Float, cover: Int) {
        val mine = newFx.filter { it.front == front }.toSet()
        val changed = mine != fx
        fx = mine
        this.strength = strength.coerceIn(0.1f, 1f)
        this.intensity = intensity
        this.cover = cover.coerceIn(0, 100)
        if (changed) resetParticles()
        visibility = if (fx.isEmpty()) View.INVISIBLE else View.VISIBLE
        kick()
    }

    fun setRunning(r: Boolean) {
        running = r
        lastNs = 0L
        kick()
    }

    private fun kick() {
        if (running && fx.isNotEmpty()) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetParticles()
    }

    private fun resetParticles() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (builtW != width || builtH != height) {
            builtW = width; builtH = height
            cloudBmps.forEachIndexed { i, b -> b?.recycle(); cloudBmps[i] = null }
            fogBmp?.recycle(); fogBmp = null
            sunShader = null
        }
        java.util.Arrays.fill(dS, 0)
        initSnow(w, h)
        initClouds(w, h)
        initStars(w, h)
        flash = 0f
    }

    override fun onDraw(c: Canvas) {
        if (fx.isEmpty() || width == 0 || height == 0) return
        val now = System.nanoTime()
        var dt = if (lastNs == 0L) frameMs / 1000f else (now - lastNs) / 1e9f
        lastNs = now
        if (dt > 0.25f) dt = 0.25f
        t += dt
        trackPerf(dt)

        val w = width.toFloat()
        val h = height.toFloat()
        val q = (intensity * quality)

        if (Fx.SUN in fx) drawSun(c, w, h)
        if (Fx.STARS in fx) drawStars(c, q)
        if (Fx.FOG in fx) drawFog(c, w, h, dt)
        if (Fx.CLOUDS in fx) drawClouds(c, w, h, dt, q)
        if (Fx.RAIN in fx || Fx.STORM in fx) drawRain(c, w, h, dt, q)
        if (Fx.SNOW in fx) drawSnow(c, w, h, dt, q)
        if (Fx.STORM in fx) drawFlash(c, w, h, dt)

        if (running) postInvalidateDelayed(frameMs)
    }

    private fun trackPerf(dt: Float) {
        frameEma = frameEma * 0.9f + dt * 1000f * 0.1f
        perfTimer += dt
        if (perfTimer < 3f) return
        perfTimer = 0f
        if (frameEma > frameMs * 1.7f && quality > 0.3f) {
            quality = max(0.3f, quality * 0.75f)
            goodTime = 0f
            Diag.log(String.format(java.util.Locale.US, "Efekty: obniżam jakość do %.0f%% (klatka %.0f ms)", quality * 100, frameEma))
        } else if (frameEma < frameMs * 1.25f && quality < 1f) {
            goodTime += 3f
            if (goodTime >= 30f) { quality = min(1f, quality * 1.15f); goodTime = 0f }
        }
        Status.effectsQuality = quality
    }

    // ------------------------------------------------------------------ DESZCZ (krople na szybie)
    private val maxDrops = 140
    private val dX = FloatArray(maxDrops)
    private val dY = FloatArray(maxDrops)
    private val dR = FloatArray(maxDrops)
    private val dV = FloatArray(maxDrops)
    private val dTr = FloatArray(maxDrops)
    private val dMax = FloatArray(maxDrops)
    private val dS = IntArray(maxDrops) // 0 brak, 1 osiadła, 2 spływa
    private var spawnAcc = 0f
    private val pDropFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val pDropEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE }
    private val pDropHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val pTrail = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDDEBFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val oval = RectF()

    private fun drawRain(c: Canvas, w: Float, h: Float, dt: Float, q: Float) {
        val base = min(w, h)
        val st = if (Fx.STORM in fx) 1f else strength
        val rate = (3f + 24f * st) * q
        spawnAcc += rate * dt
        while (spawnAcc >= 1f) {
            spawnAcc -= 1f
            val i = dS.indexOf(0)
            if (i < 0) { spawnAcc = 0f; break }
            dS[i] = 1
            dX[i] = rnd.nextFloat() * w
            dY[i] = rnd.nextFloat() * h
            dR[i] = base * (0.003f + rnd.nextFloat() * 0.006f)
            dMax[i] = base * (0.011f + rnd.nextFloat() * 0.012f)
            dV[i] = 0f
        }
        for (i in 0 until maxDrops) {
            when (dS[i]) {
                1 -> {
                    dR[i] += base * 0.0012f * dt * (0.5f + st)
                    if (dR[i] >= dMax[i] || rnd.nextFloat() < 0.015f * dt) {
                        dS[i] = 2; dV[i] = base * 0.04f; dTr[i] = dY[i]
                    }
                }
                2 -> {
                    dV[i] = min(dV[i] + base * 0.8f * dt, base * 1.1f)
                    dY[i] += dV[i] * dt
                    dX[i] += sin(t * 3f + i) * base * 0.02f * dt
                    val maxTrail = base * 0.22f
                    if (dY[i] - dTr[i] > maxTrail) dTr[i] = dY[i] - maxTrail
                    dR[i] = max(dR[i] - base * 0.002f * dt, dMax[i] * 0.55f)
                    if (dTr[i] > h + dR[i]) dS[i] = 0
                }
            }
        }
        pTrail.alpha = (38 * dim).toInt()
        for (i in 0 until maxDrops) if (dS[i] == 2) {
            pTrail.strokeWidth = dR[i] * 0.6f
            c.drawLine(dX[i], dTr[i], dX[i], dY[i], pTrail)
        }
        pDropFill.alpha = (30 * dim).toInt()
        pDropEdge.alpha = (75 * dim).toInt()
        pDropHi.alpha = (170 * dim).toInt()
        for (i in 0 until maxDrops) {
            if (dS[i] == 0) continue
            val x = dX[i]; val y = dY[i]; val r = dR[i]
            if (dS[i] == 2) {
                oval.set(x - r * 0.85f, y - r * 1.25f, x + r * 0.85f, y + r)
                c.drawOval(oval, pDropFill)
                pDropEdge.strokeWidth = max(1f, r * 0.16f)
                c.drawOval(oval, pDropEdge)
            } else {
                c.drawCircle(x, y, r, pDropFill)
                pDropEdge.strokeWidth = max(1f, r * 0.16f)
                c.drawCircle(x, y, r * 0.92f, pDropEdge)
            }
            c.drawCircle(x - r * 0.35f, y - r * 0.4f, max(0.8f, r * 0.22f), pDropHi)
        }
    }

    // ------------------------------------------------------------------ ŚNIEG
    private val maxFlakes = 170
    private val fX = FloatArray(maxFlakes)
    private val fY = FloatArray(maxFlakes)
    private val fR = FloatArray(maxFlakes)
    private val fV = FloatArray(maxFlakes)
    private val fP = FloatArray(maxFlakes)
    private val fA = FloatArray(maxFlakes)
    private val pFlake = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    private fun initSnow(w: Float, h: Float) {
        val base = min(w, h)
        for (i in 0 until maxFlakes) {
            val layer = i % 3
            fX[i] = rnd.nextFloat() * w
            fY[i] = rnd.nextFloat() * h
            fR[i] = base * when (layer) { 0 -> 0.003f + rnd.nextFloat() * 0.002f; 1 -> 0.006f + rnd.nextFloat() * 0.003f; else -> 0.010f + rnd.nextFloat() * 0.004f }
            fV[i] = base * when (layer) { 0 -> 0.05f; 1 -> 0.09f; else -> 0.15f } * (0.8f + rnd.nextFloat() * 0.4f)
            fP[i] = rnd.nextFloat() * 6.28f
            fA[i] = base * (0.01f + rnd.nextFloat() * 0.03f)
        }
    }

    private fun drawSnow(c: Canvas, w: Float, h: Float, dt: Float, q: Float) {
        val count = ((30 + 130 * strength) * q).toInt().coerceIn(10, maxFlakes)
        for (i in 0 until count) {
            fY[i] += fV[i] * dt
            fP[i] += dt * (0.6f + (i % 5) * 0.15f)
            if (fY[i] > h + fR[i]) { fY[i] = -fR[i]; fX[i] = rnd.nextFloat() * w }
            pFlake.alpha = ((when (i % 3) { 0 -> 110; 1 -> 170; else -> 225 }) * dim).toInt()
            c.drawCircle(fX[i] + sin(fP[i]) * fA[i], fY[i], fR[i], pFlake)
        }
    }

    // ------------------------------------------------------------------ BURZA (błyski)
    private var flash = 0f
    private var nextFlash = 3f
    private var secondFlashIn = -1f
    private val pFlash = Paint().apply { color = 0xFFE8F0FF.toInt() }

    private fun drawFlash(c: Canvas, w: Float, h: Float, dt: Float) {
        nextFlash -= dt
        if (nextFlash <= 0f) {
            if (allowFlash) {
                flash = 0.5f + rnd.nextFloat() * 0.3f
                if (rnd.nextFloat() < 0.4f) secondFlashIn = 0.12f + rnd.nextFloat() * 0.15f
            }
            nextFlash = 4f + rnd.nextFloat() * 12f
        }
        if (secondFlashIn > 0f) {
            secondFlashIn -= dt
            if (secondFlashIn <= 0f && allowFlash) flash = max(flash, 0.4f + rnd.nextFloat() * 0.3f)
        }
        if (flash > 0.01f) {
            pFlash.alpha = (255 * flash * dim).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, w, h, pFlash)
            flash -= flash * dt * 6f + dt * 0.3f
            if (flash < 0f) flash = 0f
        }
    }

    // ------------------------------------------------------------------ CHMURY (górna część ekranu)
    private val cloudBmps = arrayOfNulls<Bitmap>(3)
    private val maxClouds = 7
    private val cX = FloatArray(maxClouds)
    private val cY = FloatArray(maxClouds)
    private val cV = FloatArray(maxClouds)
    private val cSc = FloatArray(maxClouds)
    private val cB = IntArray(maxClouds)
    private val pCloud = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val grayFilter = PorterDuffColorFilter(0xFFA9B2BF.toInt(), PorterDuff.Mode.MULTIPLY)
    private val dst = RectF()

    private fun buildCloudBitmaps(w: Float, h: Float) {
        val bw = (w * 0.5f).toInt().coerceAtLeast(64)
        val bh = (h * 0.26f).toInt().coerceAtLeast(32)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (k in cloudBmps.indices) {
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val cc = Canvas(bmp)
            repeat(9) {
                val px = bw * (0.18f + 0.64f * rnd.nextFloat())
                val py = bh * (0.42f + 0.16f * rnd.nextFloat())
                val pr = bh * (0.2f + 0.2f * rnd.nextFloat())
                p.shader = RadialGradient(px, py, pr, intArrayOf(0x70FFFFFF, 0x38FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                cc.drawCircle(px, py, pr, p)
            }
            cloudBmps[k] = bmp
        }
    }

    private fun initClouds(w: Float, h: Float) {
        for (i in 0 until maxClouds) {
            cX[i] = -w * 0.5f + rnd.nextFloat() * w * 1.4f
            cY[i] = -h * 0.06f + rnd.nextFloat() * h * 0.16f
            cV[i] = w * (0.006f + rnd.nextFloat() * 0.012f)
            cSc[i] = 0.8f + rnd.nextFloat() * 0.5f
            cB[i] = rnd.nextInt(3)
        }
    }

    private fun drawClouds(c: Canvas, w: Float, h: Float, dt: Float, q: Float) {
        if (cloudBmps[0] == null) buildCloudBitmaps(w, h)
        val count = ((1f + cover / 18f) * min(1f, q)).toInt().coerceIn(1, maxClouds)
        pCloud.alpha = (min(255, 110 + cover) * dim).toInt()
        pCloud.colorFilter = if (cover >= 85) grayFilter else null
        for (i in 0 until count) {
            val b = cloudBmps[cB[i]] ?: continue
            val bw = b.width * cSc[i]
            val bh = b.height * cSc[i]
            cX[i] += cV[i] * dt
            if (cX[i] > w) cX[i] = -bw - rnd.nextFloat() * w * 0.2f
            dst.set(cX[i], cY[i], cX[i] + bw, cY[i] + bh)
            c.drawBitmap(b, null, dst, pCloud)
        }
    }

    // ------------------------------------------------------------------ SŁOŃCE (halo + blik)
    private var sunShader: RadialGradient? = null
    private var rayShader: RadialGradient? = null
    private val raysPath = Path()
    private var sunX = 0f
    private var sunY = 0f
    private val pSun = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRay = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pFlare = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flareF = floatArrayOf(0.45f, 0.62f, 0.78f, 1.05f)
    private val flareR = floatArrayOf(0.03f, 0.065f, 0.02f, 0.1f)
    private val flareC = intArrayOf(0x22FFE0B0, 0x18B0D0FF, 0x28FFFFFF, 0x14FFD0A0)

    private fun buildSun(w: Float, h: Float) {
        sunX = w * 0.86f
        sunY = h * 0.04f
        val r = max(w, h) * 0.55f
        sunShader = RadialGradient(sunX, sunY, r, intArrayOf(0x66FFF3D0, 0x26FFE3A0, 0x00FFE0A0),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        rayShader = RadialGradient(sunX, sunY, r * 0.9f, 0x30FFF6E0, 0x00FFF6E0, Shader.TileMode.CLAMP)
        raysPath.reset()
        val len = r * 0.9f
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val a1 = a - Math.toRadians(1.6)
            val a2 = a + Math.toRadians(1.6)
            raysPath.moveTo(sunX, sunY)
            raysPath.lineTo(sunX + (cos(a1) * len).toFloat(), sunY + (sin(a1) * len).toFloat())
            raysPath.lineTo(sunX + (cos(a2) * len).toFloat(), sunY + (sin(a2) * len).toFloat())
            raysPath.close()
        }
    }

    private fun drawSun(c: Canvas, w: Float, h: Float) {
        if (sunShader == null) buildSun(w, h)
        val pulse = 0.8f + 0.2f * sin(t * 0.5f)
        pSun.shader = sunShader
        pSun.alpha = (255 * pulse * dim).toInt()
        c.drawCircle(sunX, sunY, max(w, h) * 0.55f, pSun)

        c.save()
        c.rotate(t * 2f, sunX, sunY)
        pRay.shader = rayShader
        pRay.alpha = (255 * pulse * dim).toInt()
        c.drawPath(raysPath, pRay)
        c.restore()

        val dx = w * 0.45f - sunX
        val dy = h * 0.6f - sunY
        val base = min(w, h)
        for (k in flareF.indices) {
            pFlare.color = flareC[k]
            pFlare.alpha = (Color_alpha(flareC[k]) * pulse * dim).toInt()
            c.drawCircle(sunX + dx * flareF[k], sunY + dy * flareF[k], base * flareR[k], pFlare)
        }
    }

    private fun Color_alpha(c: Int) = (c ushr 24) and 0xFF

    // ------------------------------------------------------------------ MGŁA
    private var fogBmp: Bitmap? = null
    private val fogY = floatArrayOf(0.18f, 0.48f, 0.72f)
    private val fogSpeed = floatArrayOf(0.010f, 0.006f, 0.014f)
    private val fogOff = floatArrayOf(0f, 0.3f, 0.6f)
    private val pFog = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun buildFog(w: Float, h: Float) {
        val bw = w.toInt().coerceAtLeast(64)
        val bh = (h * 0.35f).toInt().coerceAtLeast(32)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val cc = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(14) {
            val px = rnd.nextFloat() * bw
            val py = bh * (0.4f + 0.2f * rnd.nextFloat())
            val pr = bh * (0.9f + 0.6f * rnd.nextFloat())
            for (copy in -1..1) {
                val x = px + copy * bw
                cc.save()
                cc.scale(1f, 0.35f, x, py)
                p.shader = RadialGradient(x, py, pr, intArrayOf(0x2EFFFFFF, 0x14FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                cc.drawCircle(x, py, pr, p)
                cc.restore()
            }
        }
        fogBmp = bmp
    }

    private fun drawFog(c: Canvas, w: Float, h: Float, dt: Float) {
        if (fogBmp == null) buildFog(w, h)
        val b = fogBmp ?: return
        val bw = b.width.toFloat()
        pFog.alpha = (230 * dim).toInt()
        for (i in fogY.indices) {
            fogOff[i] = (fogOff[i] + fogSpeed[i] * dt) % 1f
            val x = fogOff[i] * bw
            val y = h * fogY[i] - b.height / 2f
            c.drawBitmap(b, x - bw, y, pFog)
            c.drawBitmap(b, x, y, pFog)
        }
    }

    // ------------------------------------------------------------------ GWIAZDY (bezchmurna noc)
    private val maxStars = 60
    private val sX = FloatArray(maxStars)
    private val sY = FloatArray(maxStars)
    private val sR = FloatArray(maxStars)
    private val sP = FloatArray(maxStars)
    private val sF = FloatArray(maxStars)
    private val pStar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    private fun initStars(w: Float, h: Float) {
        val base = min(w, h)
        for (i in 0 until maxStars) {
            sX[i] = rnd.nextFloat() * w
            sY[i] = rnd.nextFloat() * h * 0.65f
            sR[i] = base * (0.0012f + rnd.nextFloat() * 0.0025f)
            sP[i] = rnd.nextFloat() * 6.28f
            sF[i] = 0.4f + rnd.nextFloat() * 1.2f
        }
    }

    private fun drawStars(c: Canvas, q: Float) {
        val count = (maxStars * min(1f, q)).toInt().coerceIn(10, maxStars)
        for (i in 0 until count) {
            val tw = 0.5f + 0.5f * sin(t * sF[i] + sP[i])
            pStar.alpha = ((50 + 150 * tw) * dim).toInt()
            c.drawCircle(sX[i], sY[i], max(0.8f, sR[i]), pStar)
        }
    }
}
