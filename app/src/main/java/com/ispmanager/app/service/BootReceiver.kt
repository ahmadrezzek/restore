package com.ispmanager.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ispmanager.app.data.MonitorPrefs

/** Restarts the background alerts after the phone reboots, if they were switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && MonitorPrefs(context).enabled) {
            try {
                MonitorService.start(context)
            } catch (e: Exception) {
                // Some phones block this; the user can switch the alerts on again from the app.
            }
        }
    }
}
