package com.example.voicegate

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.voicegate.db.SettingsStore
import com.example.voicegate.engine.CommandExecutor
import com.example.voicegate.engine.VoiceCommand
import com.example.voicegate.ui.theme.VoiceGateTheme

/**
 * Lock-screen companion activity.
 * Keeps the device's default PIN / Face / Fingerprint lock screen active.
 * When the owner speaks a command while locked, this activity wakes the screen,
 * shows the verified command, and calls requestDismissKeyguard() so Fingerprint/Face/PIN
 * immediately unlocks and executes the queued command.
 */
class UnlockAndExecuteActivity : ComponentActivity() {

    companion object {
        @Volatile
        var pendingCommand: VoiceCommand? = null
    }

    private lateinit var executor: CommandExecutor
    private lateinit var settingsStore: SettingsStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        executor = CommandExecutor(this)
        settingsStore = SettingsStore(this)

        val commandLabel = intent.getStringExtra("command_label") ?: "Unlock Phone"

        setContent {
            VoiceGateTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0F172A)),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Owner Voice Verified",
                                color = Color(0xFF10B981),
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Queued: $commandLabel",
                                color = Color.White,
                                fontSize = 16.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Complete Fingerprint, Face, or PIN to continue",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(24.dp))
                            Button(
                                onClick = { dismissKeyguardAndRun() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.LockOpen, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Unlock & Execute")
                            }
                        }
                    }
                }
            }
        }

        dismissKeyguardAndRun()
    }

    override fun onResume() {
        super.onResume()
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isKeyguardLocked) {
            val cmd = pendingCommand
            pendingCommand = null
            if (cmd != null && cmd !is VoiceCommand.Unlock) {
                executor.executeImmediate(cmd, settingsStore.settings.value.ttsFeedback)
            }
            finish()
        }
    }

    private fun dismissKeyguardAndRun() {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                super.onDismissSucceeded()
                val cmd = pendingCommand
                pendingCommand = null
                if (cmd != null && cmd !is VoiceCommand.Unlock) {
                    executor.executeImmediate(cmd, settingsStore.settings.value.ttsFeedback)
                }
                finish()
            }

            override fun onDismissCancelled() {
                super.onDismissCancelled()
                pendingCommand = null
                finish()
            }

            override fun onDismissError() {
                super.onDismissError()
                pendingCommand = null
                finish()
            }
        })
    }

    override fun onDestroy() {
        executor.release()
        super.onDestroy()
    }
}
