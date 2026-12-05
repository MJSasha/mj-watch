package dev.mjwatch.playback

import android.content.Context

class VideoBackdropPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("playback-preferences", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("backdrop-enabled", true)
        set(value) { prefs.edit().putBoolean("backdrop-enabled", value).apply() }

    var brightness: Int
        get() = prefs.getInt("backdrop-brightness", DefaultBackdropBrightness)
        set(value) { prefs.edit().putInt("backdrop-brightness", value).apply() }

    var transitionMs: Int
        get() = prefs.getInt("backdrop-transition-ms", DefaultBackdropTransitionMs)
        set(value) { prefs.edit().putInt("backdrop-transition-ms", value).apply() }
}

internal const val DefaultBackdropBrightness = 90
internal const val DefaultBackdropTransitionMs = 900
