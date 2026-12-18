package com.example.snow

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import kotlin.math.sqrt

class SnowAccessibilityService : AccessibilityService(), SensorEventListener {

    private lateinit var wm: WindowManager
    private lateinit var sm: SensorManager
    private lateinit var prefs: SharedPreferences
    private lateinit var s: SnowSettings
    private var view: SnowView? = null
    private val handler = Handler(Looper.getMainLooper())

    private var onHome = false
    private var screenOn = true
    private var sensorsOn = false
    private var scanPending = false
    private var budget = 0
    private val g = FloatArray(3)
    private var lastShake = 0L
    private var lastClear = 0L

    private val density get() = resources.displayMetrics.density

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        s = SnowSettings(prefs)
        view?.reload()
        if (key == "clear") view?.clearPiles()
        applyState()
        scheduleScan(false)
    }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action != Intent.ACTION_SCREEN_OFF
            applyState()
        }
    }

    private val scanRunnable = Runnable { scanPending = false; scan() }

    // ---------------------------------------------------------------- жизненный цикл

    override fun onServiceConnected() {
        prefs = Prefs.get(this)
        s = SnowSettings(prefs)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sm = getSystemService(SENSOR_SERVICE) as SensorManager

        val v = SnowView(this)
        v.visibility = View.GONE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,   // не требует разрешения «поверх окон»
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28)
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        wm.addView(v, lp)
        view = v

        registerReceiver(screenRx, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })

        // где мы сейчас?
        onHome = rootInActiveWindow?.let { it.packageName?.toString() == homePackage() } ?: false
        applyState()
        scheduleScan(false)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        setSensors(false)
        runCatching { unregisterReceiver(screenRx) }
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefListener) }
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- события

    private fun homePackage(): String? =
        packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName

    private fun ignoredPackages(): Set<String> {
        val set = hashSetOf("com.android.systemui", packageName)
        runCatching {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .enabledInputMethodList.forEach { set.add(it.packageName) }
        }
        return set
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (view == null) return
        val pkg = e.packageName?.toString() ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg in ignoredPackages()) return           // шторка, клавиатура — состояние не меняем
                val home = pkg == homePackage()
                onHome = home
                view?.hideShelves()
                applyState()
                if (home) scheduleScan(true)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> if (onHome && pkg == homePackage()) {
                view?.hideShelves()          // страница двигается — сугробы временно прячем
                scheduleScan(true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> if (onHome && pkg == homePackage()) {
                scheduleScan(false)
            }
        }
    }

    /** reset=true: «дребезг» (ждём, пока прокрутка закончится); false: не чаще раза в 350 мс. */
    private fun scheduleScan(reset: Boolean) {
        if (!onHome) return
        if (reset) handler.removeCallbacks(scanRunnable) else if (scanPending) return
        scanPending = true
        handler.postDelayed(scanRunnable, 350)
    }

    // ---------------------------------------------------------------- поиск иконок

    private fun scan() {
        val v = view ?: return
        if (!onHome || !s.enabled || !s.pilesOn) { v.hideShelves(); return }
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != homePackage()) return   // сверху шторка/другое окно
            val found = ArrayList<ShelfInfo>()
            budget = 4000
            collect(root, found, 0)
            v.setShelves(found)
        } finally {
            release(root)
        }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<ShelfInfo>, depth: Int) {
        if (--budget < 0 || depth > 25) return
        if (!n.isVisibleToUser) return                    // отсекает соседние страницы рабочего стола
        val r = Rect()
        n.getBoundsInScreen(r)
        val d = density
        val sw = resources.displayMetrics.widthPixels
        val w = r.width(); val h = r.height()
        val isIcon = (n.isClickable || n.isLongClickable) &&
                w >= 36 * d && w <= 0.3f * sw &&
                h >= 36 * d && h <= 170 * d && h <= w * 2.2f
        if (isIcon) {
            val label = n.text?.toString() ?: n.contentDescription?.toString() ?: ""
            val key = "$label|${(r.left / (8 * d)).toInt()}|${(r.top / (8 * d)).toInt()}"
            val iw = w * s.iconW / 100f
            out.add(ShelfInfo(key, r.left + (w - iw) / 2f, r.top + s.shelf * d, iw))
            return
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, out, depth + 1)
            release(c)
        }
    }

    @Suppress("DEPRECATION")
    private fun release(n: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) n.recycle() }

    // ---------------------------------------------------------------- показ / датчики

    private fun applyState() {
        val v = view ?: return
        val show = s.enabled && screenOn && (onHome || !s.homeOnly)
        v.visibility = if (show) View.VISIBLE else View.GONE
        v.setPaused(!show)
        setSensors(show)
        if (!onHome) v.hideShelves()
    }

    private fun setSensors(on: Boolean) {
        if (on == sensorsOn) return
        sensorsOn = on
        if (on) {
            sm.registerListener(this, sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_GAME)
            sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        } else sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val now = SystemClock.elapsedRealtime()
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                for (i in 0..2) g[i] = 0.9f * g[i] + 0.1f * e.values[i]
                view?.tilt = g[0]
                if (s.shakeOn) {
                    val lx = e.values[0] - g[0]; val ly = e.values[1] - g[1]; val lz = e.values[2] - g[2]
                    val mag = sqrt(lx * lx + ly * ly + lz * lz)
                    val thr = 22f - 1.8f * s.shakeSens
                    if (mag > thr && now - lastShake > 500) {
                        lastShake = now
                        view?.shake(((mag - thr) / thr + 0.4f).coerceIn(0.3f, 1f))
                    }
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (!s.shakeOn) return
                val w = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                val thr = 9f - 0.7f * s.shakeSens
                if (w > thr && now - lastShake > 500) {
                    lastShake = now
                    view?.shake(((w - thr) / thr + 0.4f).coerceIn(0.3f, 1f))
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
