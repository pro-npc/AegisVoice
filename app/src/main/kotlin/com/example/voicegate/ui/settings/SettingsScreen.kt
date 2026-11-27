package com.example.voicegate.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.voicegate.VoiceGateViewModel
import com.example.voicegate.db.VoiceGateSettings
import com.example.voicegate.service.VoiceGateAccessibilityService

@Composable
fun SettingsScreen(
    settings: VoiceGateSettings,
    updateState: VoiceGateViewModel.UpdateUiState,
    onToggleTts: (Boolean) -> Unit,
    onToggleBoot: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit
) {
    val context = LocalContext.current
    var refreshKey by remember { mutableIntStateOf(0) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshKey++ }

    val hasMic = remember(refreshKey) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val hasPhoneAndContacts = remember(refreshKey) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotifications = remember(refreshKey) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    val hasAccessibility = remember(refreshKey) { VoiceGateAccessibilityService.isEnabled() }
    val ignoringBattery = remember(refreshKey) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1120), Color(0xFF1E293B))))
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings & Permissions", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            Text("Default device lock screen stays active; VoiceGate adds voice unlock & commands", fontSize = 12.sp, color = Color(0xFF94A3B8))
        }

        item {
            PermissionRow(
                title = "Microphone (Required)",
                subtitle = "For wake word, voice verification & commands",
                granted = hasMic,
                onAction = { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
            )
        }

        item {
            PermissionRow(
                title = "Accessibility (For Lock & Screenshot)",
                subtitle = "Locks screen while keeping Fingerprint, Face & PIN intact",
                granted = hasAccessibility,
                onAction = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (_: Exception) {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                }
            )
        }

        item {
            PermissionRow(
                title = "Contacts & Phone (For \"Call ...\")",
                subtitle = "Look up contacts and place calls hands-free",
                granted = hasPhoneAndContacts,
                onAction = {
                    permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
                }
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item {
                PermissionRow(
                    title = "Notifications",
                    subtitle = "Shows persistent VoiceGate Guard indicator",
                    granted = hasNotifications,
                    onAction = { permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                )
            }
        }

        item {
            PermissionRow(
                title = "Unrestricted Battery (Recommended)",
                subtitle = "Prevents Moto/Android from killing background listening",
                granted = ignoringBattery,
                onAction = {
                    try {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(fallback)
                    }
                }
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Voice Feedback (TTS)", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Speak confirmations like \"Opening YouTube\"", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        Switch(checked = settings.ttsFeedback, onCheckedChange = onToggleTts)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Start on Boot", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Attempt to start guard when phone restarts", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        Switch(checked = settings.autoStartOnBoot, onCheckedChange = onToggleBoot)
                    }
                }
            }
        }

        // App Updates Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("App Updates", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Current version: v${updateState.currentVersion}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onCheckUpdate,
                            enabled = !updateState.isChecking && !updateState.isDownloading
                        ) {
                            Text(if (updateState.isChecking) "Checking..." else "Check Update")
                        }
                    }

                    updateState.statusMessage?.let { msg ->
                        Text(
                            msg,
                            color = if (updateState.updateInfo?.isUpdateAvailable == true) Color(0xFF10B981) else Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }

                    if (updateState.updateInfo?.isUpdateAvailable == true) {
                        if (updateState.updateInfo.releaseNotes.isNotBlank()) {
                            Text(
                                updateState.updateInfo.releaseNotes,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp
                            )
                        }
                        if (updateState.isDownloading) {
                            LinearProgressIndicator(
                                progress = { updateState.downloadProgress },
                                modifier = Modifier.fillMaxWidth(),
                                drawStopIndicator = {}
                            )
                        } else {
                            Button(
                                onClick = onDownloadUpdate,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.SystemUpdate, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Download & Install v${updateState.updateInfo.latestVersion}", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (granted) Color(0xFF10B981) else Color(0xFFF59E0B),
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
            if (!granted) {
                TextButton(onClick = onAction) {
                    Text("Enable", color = Color(0xFF3B82F6), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
