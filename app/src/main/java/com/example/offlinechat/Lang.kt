package com.example.offlinechat

import android.content.Context
import androidx.compose.runtime.mutableStateOf

object Lang {
    val bn = mutableStateOf(false)
}

fun tr(en: String, bn: String): String = if (Lang.bn.value) bn else en

class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("offlineradio", Context.MODE_PRIVATE)

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) {
            sp.edit().putString("name", v).apply()
        }

    var room: String
        get() = sp.getString("room", "") ?: ""
        set(v) {
            sp.edit().putString("room", v).apply()
        }

    var bn: Boolean
        get() = sp.getBoolean("bn", false)
        set(v) {
            sp.edit().putBoolean("bn", v).apply()
        }
}
