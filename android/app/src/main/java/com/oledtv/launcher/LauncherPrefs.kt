package com.oledtv.launcher

import android.content.Context
import java.io.File

class LauncherPrefs(context: Context) {

    companion object {
        const val BG_AURORA = "aurora"
        const val BG_BLACK = "black"
        const val BG_STARS = "stars"
        const val BG_PHOTO = "photo"
        const val CUSTOM_WALLPAPER_FILE = "custom_wallpaper.jpg"
    }

    private val prefs = context.getSharedPreferences("oled_launcher_prefs", Context.MODE_PRIVATE)

    var bgMode: String
        get() = prefs.getString("bg_mode", BG_AURORA) ?: BG_AURORA
        set(value) {
            prefs.edit().putString("bg_mode", value).apply()
        }

    fun customPhotoFile(context: Context): File = File(context.filesDir, CUSTOM_WALLPAPER_FILE)

    fun hasCustomPhoto(context: Context): Boolean = customPhotoFile(context).exists()

    fun getHdmiPort(consoleId: String, defaultPort: Int): Int =
        prefs.getInt("hdmi_$consoleId", defaultPort).coerceIn(0, 4)

    fun setHdmiPort(consoleId: String, port: Int) {
        prefs.edit().putInt("hdmi_$consoleId", port.coerceIn(0, 4)).apply()
    }
}
