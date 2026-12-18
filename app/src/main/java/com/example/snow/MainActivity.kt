package com.example.snow

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs.get(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { addView(root) })

        status = TextView(this).apply { textSize = 16f }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Открыть настройки спец. возможностей"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        root.addView(TextView(this).apply {
            text = "Включите «Снег на рабочем столе» в списке служб. Если Android 13+ пишет " +
                    "«Ограниченная настройка» и пункт серый: Настройки → Приложения → это приложение → " +
                    "⋮ (меню) → «Разрешить ограниченные настройки», затем повторите."
            textSize = 13f
        })

        header("Общее")
        check("Снег включён", "enabled", true)
        check("Только на рабочем столе", "homeonly", true)
        root.addView(Button(this).apply {
            text = "Очистить сугробы"
            setOnClickListener { prefs.edit().putLong("clear", System.currentTimeMillis()).apply() }
        })

        header("Снегопад")
        slider("Интенсивность", "intensity", 0, 100, 40)
        slider("Размер снежинок", "size", 1, 10, 4)
        slider("Скорость падения", "speed", 1, 10, 4)

        header("Сугробы на иконках")
        check("Накапливать снег на иконках", "piles", true)
        slider("Скорость накопления", "accum", 0, 10, 5)
        slider("Макс. высота сугроба (dp)", "maxpile", 2, 40, 14)
        slider("Таяние", "melt", 0, 10, 0)
        slider("Сдвиг сугроба вниз от верха иконки (dp)", "shelf", 0, 40, 6)
        slider("Ширина сугроба (% иконки)", "iconw", 30, 100, 60)

        header("Датчики")
        check("Стряхивать встряской / поворотом (гироскоп)", "shakeon", true)
        slider("Чувствительность стряхивания", "shake", 1, 10, 5)
        check("Ветер при наклоне телефона", "tilton", true)
        slider("Сила ветра", "wind", 0, 100, 50)
        check("Сугробы сползают при сильном наклоне", "shed", true)
    }

    override fun onResume() {
        super.onResume()
        status.text = if (a11yEnabled()) "Служба включена ✓" else "Служба выключена — включите её в спец. возможностях"
    }

    private fun a11yEnabled(): Boolean {
        val v = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        return v.split(':').any { it.startsWith("$packageName/") }
    }

    private fun header(t: String) {
        root.addView(TextView(this).apply {
            text = t; textSize = 18f
            setPadding(0, (20 * resources.displayMetrics.density).toInt(), 0, 0)
        })
    }

    private fun check(title: String, key: String, def: Boolean) {
        root.addView(Switch(this).apply {
            text = title; isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply() }
        })
    }

    private fun slider(title: String, key: String, min: Int, max: Int, def: Int) {
        val tv = TextView(this)
        val sb = SeekBar(this)
        val cur = prefs.getInt(key, def)
        sb.max = max - min
        sb.progress = cur - min
        tv.text = "$title: $cur"
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                val v = p + min
                tv.text = "$title: $v"
                if (user) prefs.edit().putInt(key, v).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(tv); root.addView(sb)
    }
}
