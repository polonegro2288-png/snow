package com.example.snow

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    fun get(c: Context): SharedPreferences = c.getSharedPreferences("snow", Context.MODE_PRIVATE)
}

/** Снимок настроек. Значения по умолчанию должны совпадать с ползунками в MainActivity. */
class SnowSettings(p: SharedPreferences) {
    val enabled = p.getBoolean("enabled", true)
    val homeOnly = p.getBoolean("homeonly", true)   // только на рабочем столе
    val intensity = p.getInt("intensity", 40)       // 0..100
    val size = p.getInt("size", 4)                  // 1..10
    val speed = p.getInt("speed", 4)                // 1..10
    val windSens = p.getInt("wind", 50)             // 0..100
    val shakeSens = p.getInt("shake", 5)            // 1..10
    val accum = p.getInt("accum", 5)                // 0..10
    val maxPile = p.getInt("maxpile", 14)           // dp
    val melt = p.getInt("melt", 0)                  // 0..10
    val shelf = p.getInt("shelf", 6)                // dp от верха ячейки иконки до «полки»
    val iconW = p.getInt("iconw", 60)               // % ширины ячейки, занимаемой сугробом
    val pilesOn = p.getBoolean("piles", true)
    val shakeOn = p.getBoolean("shakeon", true)
    val tiltOn = p.getBoolean("tilton", true)
    val shedOn = p.getBoolean("shed", true)
}
