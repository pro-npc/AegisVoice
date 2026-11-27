package com.example.voicegate.ui.voices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.voicegate.db.SpeakerEntity
import com.example.voicegate.db.VoiceGateSettings

@Composable
fun VoicesScreen(
    speakers: List<SpeakerEntity>,
    sampleCounts: Map<Int, Int>,
    settings: VoiceGateSettings,
    onEnrollClick: () -> Unit,
    onTrainMoreClick: (SpeakerEntity) -> Unit,
    onDeleteSpeaker: (String) -> Unit,
    onMovePriority: (Int, Boolean) -> Unit,
    onUpdatePermissions: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onThresholdChange: (Float) -> Unit
) {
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
                    Text("Voice Profiles", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text("User hierarchy & per-user command permissions", fontSize = 12.sp, color = Color(0xFF94A3B8))
                }
                Button(
                    onClick = onEnrollClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.RecordVoiceOver, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Enroll")
                }
            }
        }

        // Security Threshold Preset Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Owner Verification Strictness (${String.format("%.2f", settings.ownerThreshold)})",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(0.56f to "Fast", 0.62f to "Balanced", 0.68f to "Strict").forEach { (valThresh, label) ->
                            val selected = kotlin.math.abs(settings.ownerThreshold - valThresh) < 0.02f
                            FilterChip(
                                selected = selected,
                                onClick = { onThresholdChange(valThresh) },
                                label = { Text(label) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        "#1 has highest priority when two users speak. Balanced (0.62) with multi-prototype matching is recommended.",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (speakers.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.6f))
                ) {
                    Text(
                        "No voices enrolled yet. Tap Enroll and record 30s of natural speech. Re-enrolling the same name appends more samples for higher accuracy.",
                        modifier = Modifier.padding(16.dp),
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            itemsIndexed(speakers, key = { _, s -> s.id }) { index, speaker ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "#${index + 1}",
                                color = if (index == 0) Color(0xFF10B981) else Color(0xFF3B82F6),
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp
                            )
                            Spacer(Modifier.width(10.dp))
                            Icon(
                                if (speaker.isOwner) Icons.Default.VerifiedUser else Icons.Default.Person,
                                contentDescription = null,
                                tint = if (speaker.isOwner) Color(0xFF10B981) else Color(0xFFF59E0B),
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(speaker.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                val count = sampleCounts[speaker.id] ?: 0
                                Text(
                                    "${if (speaker.isOwner) "OWNER" else "KNOWN"} • $count samples",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = { onMovePriority(speaker.id, true) },
                                enabled = index > 0
                            ) {
                                Icon(Icons.Default.KeyboardArrowUp, "Move Up", tint = if (index > 0) Color.White else Color(0xFF475569))
                            }
                            IconButton(
                                onClick = { onMovePriority(speaker.id, false) },
                                enabled = index < speakers.lastIndex
                            ) {
                                Icon(Icons.Default.KeyboardArrowDown, "Move Down", tint = if (index < speakers.lastIndex) Color.White else Color(0xFF475569))
                            }
                            IconButton(onClick = { onDeleteSpeaker(speaker.name) }) {
                                Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFEF4444))
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = speaker.canUnlock,
                                onClick = {
                                    onUpdatePermissions(speaker.id, !speaker.canUnlock, speaker.canOpenApps, speaker.canCall, speaker.canControlDevice)
                                },
                                label = { Text("Unlock", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = speaker.canOpenApps,
                                onClick = {
                                    onUpdatePermissions(speaker.id, speaker.canUnlock, !speaker.canOpenApps, speaker.canCall, speaker.canControlDevice)
                                },
                                label = { Text("Apps", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = speaker.canCall,
                                onClick = {
                                    onUpdatePermissions(speaker.id, speaker.canUnlock, speaker.canOpenApps, !speaker.canCall, speaker.canControlDevice)
                                },
                                label = { Text("Calls", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = speaker.canControlDevice,
                                onClick = {
                                    onUpdatePermissions(speaker.id, speaker.canUnlock, speaker.canOpenApps, speaker.canCall, !speaker.canControlDevice)
                                },
                                label = { Text("Controls", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { onTrainMoreClick(speaker) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Train More (Add Samples for Better Accuracy)", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
