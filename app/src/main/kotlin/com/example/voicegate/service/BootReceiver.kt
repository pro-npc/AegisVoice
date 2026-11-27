package com.example.voicegate.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.voicegate.db.SettingsStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val settings = SettingsStore(context).settings.value
            if (settings.autoStartOnBoot) {
                try {
                    VoiceGuardService.start(context)
                } catch (_: Exception) {
                    // Android 14+ may restrict microphone FGS start from boot without exemption
                }
            }
        }
    }
}
