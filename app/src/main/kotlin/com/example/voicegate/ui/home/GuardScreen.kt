package com.example.voicegate.ui.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.voicegate.db.AuditLogEntity
import com.example.voicegate.service.GuardRuntimeState
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun GuardScreen(
    guardState: GuardRuntimeState,
    enrolledCount: Int,
    auditLogs: List<AuditLogEntity>,
    onToggleGuard: () -> Unit,
    onTestIdentify: () -> Unit,
    onClearLogs: () -> Unit
) {
    val pulse = rememberInfiniteTransition(label = "guard_pulse")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (guardState.isRunning) 1.15f else 1f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "orb_scale"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1120), Color(0xFF1E293B))))
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("AegisVoice", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text("Biometric Voice Lock & Command Guard", fontSize = 12.sp, color = Color(0xFF94A3B8))
                }
                AssistChip(
                    onClick = onTestIdentify,
                    label = { Text("Quick Test", color = Color.White, fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Mic, null, tint = Color(0xFF3B82F6), modifier = Modifier.size(16.dp)) },
                    enabled = enrolledCount > 0
                )
            }
        }

        // Guard Status Orb Card
        item {
            val activeColor = when {
                guardState.isListeningForCommand -> Color(0xFFF59E0B)
                guardState.isSpeechActive -> Color(0xFF3B82F6)
                guardState.isRunning -> Color(0xFF10B981)
                else -> Color(0xFF64748B)
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, activeColor.copy(alpha = 0.4f), RoundedCornerShape(24.dp)),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.9f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(110.dp)) {
                        if (guardState.isRunning) {
                            Surface(
                                modifier = Modifier.size(96.dp).scale(scale),
                                shape = CircleShape,
                                color = activeColor.copy(alpha = 0.2f)
                            ) {}
                        }
                        Surface(
                            modifier = Modifier.size(72.dp),
                            shape = CircleShape,
                            color = activeColor.copy(alpha = 0.25f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (guardState.isRunning) Icons.Default.Shield else Icons.Default.ShieldMoon,
                                    contentDescription = null,
                                    tint = activeColor,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        guardState.statusText,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    if (guardState.liveTranscript.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Hearing: \"${guardState.liveTranscript}\"",
                            color = Color(0xFF60A5FA),
                            fontSize = 12.sp
                        )
                    } else if (guardState.isSpeechActive) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Speech detected...",
                            color = Color(0xFF60A5FA),
                            fontSize = 12.sp
                        )
                    }
                    if (guardState.lastAction.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Last: ${guardState.lastAction}",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }

                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onToggleGuard,
                        enabled = enrolledCount > 0 || guardState.isRunning,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (guardState.isRunning) Color(0xFFEF4444) else Color(0xFF3B82F6)
                        )
                    ) {
                        Icon(if (guardState.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (guardState.isRunning) "Stop Background Guard" else "Start Background Guard",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (enrolledCount == 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Enroll an Owner voice in the Voices tab first",
                            color = Color(0xFFF59E0B),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Security Audit Log Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Security & Command Log", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (auditLogs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) {
                        Text("Clear", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                }
            }
        }

        if (auditLogs.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.6f))
                ) {
                    Text(
                        "No voice triggers yet. Start Background Guard and say your wake phrase (e.g. \"Arise\" or \"Alpha open YouTube\").",
                        modifier = Modifier.padding(16.dp),
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            items(auditLogs, key = { it.id }) { log ->
                AuditLogItem(log)
            }
        }
    }
}

@Composable
private fun AuditLogItem(log: AuditLogEntity) {
    val isOwner = log.decision == "OWNER"
    val badgeColor = if (isOwner) Color(0xFF10B981) else Color(0xFFEF4444)
    val timeStr = remember(log.timestamp) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (isOwner) Icons.Default.VerifiedUser else Icons.Default.Block,
                contentDescription = null,
                tint = badgeColor,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "\"${log.transcript}\"",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Text(
                    "${log.actionExecuted} • ${log.speaker} (${String.format("%.2f", log.score)})",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(timeStr, color = Color(0xFF64748B), fontSize = 11.sp)
                Text("${log.latencyMs}ms", color = badgeColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
