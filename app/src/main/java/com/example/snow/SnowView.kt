package com.example.snow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Найденная на экране иконка: координаты в пикселях экрана. */
class ShelfInfo(val key: String, val left: Float, val y: Float, val w: Float)

class SnowView(ctx: Context) : View(ctx), Choreographer.FrameCallback {

    private class Shelf(val left: Float, val y: Float, val w: Float, val p: FloatArray)

    private val d = resources.displayMetrics.density
    private var s = SnowSettings(Prefs.get(ctx))

    // --- частицы ---
    private val n = 1500
    private val x = FloatArray(n); private val y = FloatArray(n)
    private val vx = FloatArray(n); private val vy = FloatArray(n)
    private val r = FloatArray(n); private val al = FloatArray(n)
    private val ph = FloatArray(n); private val fs = FloatArray(n)
    private val alive = BooleanArray(n)
    private var cursor = 0
    private var spawnAcc = 0f

    // --- сугробы: BINS столбиков на иконку, высота в dp ---
    private val bins = 14
    private val tmp = FloatArray(bins)
    private var shelves: List<Shelf> = emptyList()
    // сугробы запоминаются по ключу иконки, чтобы сохраняться при перелистывании страниц
    private val store = object : LinkedHashMap<String, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, FloatArray>?) = size > 300
    }

    @Volatile var tilt = 0f
    private var running = false
    private var last = 0L
    private val loc = IntArray(2)

    private val flakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF4F8FF.toInt() }
    private val rect = RectF()

    fun reload() { s = SnowSettings(Prefs.get(context)) }

    fun clearPiles() { store.values.forEach { it.fill(0f) } }

    fun hideShelves() { shelves = emptyList() }

    /** Экранные координаты -> координаты окна (на случай выреза/статус-бара). */
    fun setShelves(list: List<ShelfInfo>) {
        getLocationOnScreen(loc)
        shelves = list.map {
            Shelf(it.left - loc[0], it.y - loc[1], it.w, store.getOrPut(it.key) { FloatArray(bins) })
        }
    }

    fun setPaused(p: Boolean) {
        if (p) { running = false; Choreographer.getInstance().removeFrameCallback(this) }
        else if (!running && isAttachedToWindow) {
            running = true; last = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow() }
    override fun onDetachedFromWindow() { setPaused(true); super.onDetachedFromWindow() }

    override fun doFrame(t: Long) {
        if (!running) return
        if (last == 0L) last = t
        val dt = min((t - last) / 1e9f, 0.05f)
        last = t
        update(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun spawn(px: Float, py: Float, pvx: Float, pvy: Float) {
        for (k in 0 until n) {
            cursor = (cursor + 1) % n
            if (!alive[cursor]) {
                val i = cursor
                alive[i] = true; x[i] = px; y[i] = py; vx[i] = pvx; vy[i] = pvy
                val f = 0.6f + Random.nextFloat() * 0.8f
                fs[i] = f
                r[i] = f * (0.8f + s.size * 0.45f) * d * 0.7f
                al[i] = 0.55f + Random.nextFloat() * 0.45f
                ph[i] = Random.nextFloat() * 6.28f
                return
            }
        }
    }

    /** Стряхивание: сугробы разлетаются снежинками. strength 0.3..1 */
    fun shake(strength: Float) {
        for (sh in shelves) {
            val binW = sh.w / bins
            for (b in 0 until bins) {
                val h = sh.p[b]
                if (h < 0.4f) continue
                val cnt = (h / 3f).toInt().coerceIn(1, 5)
                for (k in 0 until cnt) {
                    spawn(
                        sh.left + (b + Random.nextFloat()) * binW,
                        sh.y - h * d - 2 * d,
                        (Random.nextFloat() - 0.5f) * 300f * d * strength,
                        -(Random.nextFloat() * 200f + 40f) * d * strength
                    )
                }
                sh.p[b] = if (strength > 0.8f) 0f else h * (1f - strength)
            }
        }
    }

    private fun update(dt: Float) {
        if (width == 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val wind = if (s.tiltOn) -tilt * (s.windSens / 100f) * 28f * d else 0f

        spawnAcc += (4f + s.intensity * 2.2f) * dt
        while (spawnAcc >= 1f) {
            spawnAcc -= 1f
            spawn(-w * 0.25f + Random.nextFloat() * w * 1.5f, -10f * d, wind * 0.5f, 0f)
        }

        val baseFall = (30f + s.speed * 22f) * d
        val k = min(1f, 2.5f * dt)
        for (i in 0 until n) {
            if (!alive[i]) continue
            ph[i] += dt * 1.5f
            val tvx = wind * fs[i] + sin(ph[i]) * 16f * d
            val tvy = baseFall * fs[i]
            vx[i] += (tvx - vx[i]) * k
            vy[i] += (tvy - vy[i]) * k
            val py = y[i]
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            if (y[i] > h + 20f || x[i] < -w * 0.5f || x[i] > w * 1.5f) { alive[i] = false; continue }
            if (s.pilesOn && vy[i] > 0f && shelves.isNotEmpty()) tryLand(i, py)
        }

        if (s.pilesOn) updatePiles(dt)
    }

    private fun tryLand(i: Int, prevY: Float) {
        val px = x[i]
        for (sh in shelves) {
            if (px < sh.left || px >= sh.left + sh.w) continue
            val bin = ((px - sh.left) / (sh.w / bins)).toInt().coerceIn(0, bins - 1)
            val top = sh.y - sh.p[bin] * d
            if (prevY < top && y[i] >= top && Random.nextFloat() < 0.3f) {
                // часть снега «прилипает», остальной летит ниже — заметает все ряды
                val inc = s.accum * 0.08f
                val mx = s.maxPile.toFloat()
                sh.p[bin] = min(sh.p[bin] + inc, mx)
                if (bin > 0) sh.p[bin - 1] = min(sh.p[bin - 1] + inc * 0.4f, mx)
                if (bin < bins - 1) sh.p[bin + 1] = min(sh.p[bin + 1] + inc * 0.4f, mx)
                alive[i] = false
                return
            }
        }
    }

    private fun updatePiles(dt: Float) {
        val diff = min(0.4f, 7f * dt)
        val shedding = s.shedOn && abs(tilt) > 3f
        val shedRate = (abs(tilt) - 3f) * 0.35f * dt
        val dir = if (-tilt >= 0) 1f else -1f
        for (sh in shelves) {
            val p = sh.p
            for (b in 0 until bins) {
                val l = p[max(b - 1, 0)]; val rr = p[min(b + 1, bins - 1)]
                tmp[b] = p[b] + diff * 0.5f * (l + rr - 2f * p[b])
            }
            for (b in 0 until bins) {
                var v = tmp[b] - s.melt * 0.03f * dt
                if (shedding && v > 0f) {
                    v -= shedRate
                    if (v > 0.5f && Random.nextFloat() < dt * 1.5f)
                        spawn(sh.left + (b + 0.5f) * sh.w / bins, sh.y - v * d, dir * 60f * d, 0f)
                }
                p[b] = max(0f, v)
            }
        }
    }

    override fun onDraw(c: Canvas) {
        if (s.pilesOn) {
            for (sh in shelves) {
                val binW = sh.w / bins
                val base = sh.y + d
                for (b in 0 until bins) {
                    val hh = sh.p[b] * (0.5f + 0.5f * sin(PI.toFloat() * (b + 0.5f) / bins)) * d
                    if (hh < 0.6f) continue
                    val l = sh.left + b * binW
                    rect.set(l - 0.5f, base - hh, l + binW + 0.5f, base)
                    val rad = min(binW / 2f, hh)
                    c.drawRoundRect(rect, rad, rad, pilePaint)
                }
            }
        }
        for (i in 0 until n) {
            if (!alive[i]) continue
            flakePaint.alpha = (al[i] * 255).toInt()
            c.drawCircle(x[i], y[i], r[i], flakePaint)
        }
    }
}
