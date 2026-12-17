package dev.soulshale.controller

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Small persistent preferences of the app (theme, palette, EULA acceptance). */
object AppPrefs {
    private const val FILE = "soulshale_prefs"
    private const val KEY_EULA = "eula_accepted"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_DYNAMIC = "dynamic_color"
    private const val KEY_PALETTE = "palette"

    private lateinit var prefs: SharedPreferences

    val eulaAccepted = MutableStateFlow(false)
    val themeMode = MutableStateFlow("system") // system | light | dark
    val dynamicColor = MutableStateFlow(true)
    val palette = MutableStateFlow("emerald")

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        eulaAccepted.value = prefs.getBoolean(KEY_EULA, false)
        themeMode.value = prefs.getString(KEY_THEME, "system") ?: "system"
        dynamicColor.value = prefs.getBoolean(KEY_DYNAMIC, true)
        palette.value = prefs.getString(KEY_PALETTE, "emerald") ?: "emerald"
    }

    fun setEulaAccepted(value: Boolean) {
        prefs.edit().putBoolean(KEY_EULA, value).apply()
        eulaAccepted.value = value
    }

    fun setThemeMode(value: String) {
        prefs.edit().putString(KEY_THEME, value).apply()
        themeMode.value = value
    }

    fun setDynamicColor(value: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC, value).apply()
        dynamicColor.value = value
    }

    fun setPalette(value: String) {
        prefs.edit().putString(KEY_PALETTE, value).apply()
        palette.value = value
    }
}
