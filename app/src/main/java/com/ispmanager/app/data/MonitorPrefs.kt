package com.ispmanager.app.data

import android.content.Context

/** Settings for the background alerts. */
class MonitorPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("monitor_prefs", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    /** Seconds between checks. */
    var intervalSec: Int
        get() = prefs.getInt("interval", 60)
        set(v) = prefs.edit().putInt("interval", v).apply()
}
