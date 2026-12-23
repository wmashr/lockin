package com.lockin.studyguard.blocker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Automatically resumes LockIn's focus monitor, active locks, and Windows LAN auto-connect
 * right after the tablet restarts or the app updates.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            LockInMonitorService.ensureRunning(context.applicationContext)
        }
    }
}
