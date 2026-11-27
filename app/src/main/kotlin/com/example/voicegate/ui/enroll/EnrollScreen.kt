package com.example.voicegate.ui.enroll

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class TrainingPrompt(
    val cue: String,
    val text: String
)

private data class TrainingPlan(
    val setupTip: String,
    val prompts: List<TrainingPrompt>
)

private fun trainingPlanFor(durationSeconds: Int): TrainingPlan = when (durationSeconds) {
    15 -> TrainingPlan(
        setupTip = "Hold phone 20–30 cm from your mouth in a quiet spot. Speak clearly at your normal pace.",
        prompts = listOf(
            TrainingPrompt(
                "Natural tone · 20–30 cm",
                "Arise Alpha, unlock my phone and open YouTube. Check my battery status and set a timer for five minutes."
            ),
            TrainingPrompt(
                "Firm command tone · 25 cm",
                "Alpha, call Mom, turn on the flashlight, and lock the screen when I am done."
            )
        )
    )
    45 -> TrainingPlan(
        setupTip = "Start at 20 cm in a quiet room, then hold at arm's length (~40 cm) for the last two lines so AegisVoice learns both distances.",
        prompts = listOf(
            TrainingPrompt(
                "Relaxed, natural · 20 cm",
                "Arise Alpha, wake up and unlock my phone. Let me check today's messages and battery level."
            ),
            TrainingPrompt(
                "Clear & steady · 20 cm",
                "The quick brown fox jumps over the lazy dog while five bright wizards watch from the quiet hill."
            ),
            TrainingPrompt(
                "Conversational · 25 cm",
                "Zero, one, two, three, four, five, six, seven, eight, nine. Every morning brings a fresh start."
            ),
            TrainingPrompt(
                "Firm command tone · 25 cm",
                "Alpha, open YouTube, open Camera, call Mom, set a timer for ten minutes, and take a screenshot."
            ),
            TrainingPrompt(
                "Slightly softer · ~40 cm",
                "Please switch my phone to vibrate mode, turn off the flashlight, and pause the music right now."
            ),
            TrainingPrompt(
                "Normal tone · ~40 cm",
                "Arise, lock the screen and keep my device protected until I speak again."
            )
        )
    )
    else -> TrainingPlan(
        setupTip = "Hold phone 20–30 cm away in a quiet room. Speak at a steady pace and vary your tone as shown below.",
        prompts = listOf(
            TrainingPrompt(
                "Natural, relaxed · 20–30 cm",
                "Arise Alpha, good morning. Unlock my phone, check the time and battery, and open my music app."
            ),
            TrainingPrompt(
                "Clear & steady · 25 cm",
                "The quick brown fox jumps over the lazy dog while five bright wizards watch from the quiet hill."
            ),
            TrainingPrompt(
                "Firm command tone · 25 cm",
                "Alpha, call Rahul, open WhatsApp, take a screenshot, and switch the phone to silent mode."
            ),
            TrainingPrompt(
                "Softer tone · ~35–40 cm",
                "Arise, turn on the flashlight, play the next track, and lock the phone before I go to sleep."
            )
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnrollScreen(
    state: EnrollUiState,
    onNameChange: (String) -> Unit,
    onOwnerChange: (Boolean) -> Unit,
    onPermChange: (EnrollUiState) -> Unit,
    onDurationChange: (Int) -> Unit,
    onStartRecording: () -> Unit,
    onBack: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val scrollState = rememberScrollState()
    val plan = remember(state.durationSeconds) { trainingPlanFor(state.durationSeconds) }
    val activePromptIndex = if (state.isRecording && plan.prompts.isNotEmpty()) {
        (state.progress * plan.prompts.size).toInt().coerceIn(0, plan.prompts.lastIndex)
    } else -1

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                )
            )
            .verticalScroll(scrollState)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Text("Enroll Voice", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }

        Spacer(Modifier.height(12.dp))

        // Name input
        OutlinedTextField(
            value = state.name,
            onValueChange = onNameChange,
            label = { Text("Speaker Name") },
            singleLine = true,
            enabled = !state.isRecording && !state.isProcessing,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color(0xFF3B82F6),
                unfocusedBorderColor = Color(0xFF475569),
                focusedLabelColor = Color(0xFF3B82F6),
                unfocusedLabelColor = Color(0xFF94A3B8),
                cursorColor = Color(0xFF3B82F6)
            )
        )

        Spacer(Modifier.height(10.dp))

        // Owner switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Grant OWNER privileges", color = Color(0xFF94A3B8), fontSize = 14.sp)
            Switch(
                checked = state.isOwner,
                onCheckedChange = onOwnerChange,
                enabled = !state.isRecording && !state.isProcessing,
                colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF3B82F6))
            )
        }

        Spacer(Modifier.height(8.dp))

        // Per-user permissions
        Text("Allowed Commands", color = Color(0xFF94A3B8), fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = state.canUnlock,
                onClick = { onPermChange(state.copy(canUnlock = !state.canUnlock)) },
                label = { Text("Unlock", fontSize = 11.sp) },
                enabled = !state.isRecording && !state.isProcessing,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = state.canOpenApps,
                onClick = { onPermChange(state.copy(canOpenApps = !state.canOpenApps)) },
                label = { Text("Apps", fontSize = 11.sp) },
                enabled = !state.isRecording && !state.isProcessing,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = state.canCall,
                onClick = { onPermChange(state.copy(canCall = !state.canCall)) },
                label = { Text("Calls", fontSize = 11.sp) },
                enabled = !state.isRecording && !state.isProcessing,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = state.canControlDevice,
                onClick = { onPermChange(state.copy(canControlDevice = !state.canControlDevice)) },
                label = { Text("Controls", fontSize = 11.sp) },
                enabled = !state.isRecording && !state.isProcessing,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(10.dp))

        // Duration selector
        Text("Training Duration", color = Color(0xFF94A3B8), fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(15, 30, 45).forEach { dur ->
                val selected = state.durationSeconds == dur
                FilterChip(
                    selected = selected,
                    onClick = { onDurationChange(dur) },
                    label = { Text(if (dur == 30) "30s (Rec.)" else "${dur}s") },
                    enabled = !state.isRecording && !state.isProcessing,
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF3B82F6),
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Guided Training Script & Instructions Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A).copy(alpha = 0.85f))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.TipsAndUpdates, null, tint = Color(0xFF3B82F6), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Guided Training Script (${state.durationSeconds}s)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Text(plan.setupTip, color = Color(0xFF94A3B8), fontSize = 12.sp, lineHeight = 17.sp)

                plan.prompts.forEachIndexed { idx, prompt ->
                    val isCurrent = idx == activePromptIndex
                    val boxModifier = if (isCurrent) {
                        Modifier
                            .fillMaxWidth()
                            .border(1.5.dp, Color(0xFF10B981), RoundedCornerShape(12.dp))
                            .background(Color(0xFF10B981).copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E293B).copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    }
                    Column(modifier = boxModifier) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${idx + 1}. ${prompt.cue}",
                                color = if (isCurrent) Color(0xFF10B981) else Color(0xFF60A5FA),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp
                            )
                            if (isCurrent) {
                                Text("READ NOW", color = Color(0xFF10B981), fontWeight = FontWeight.ExtraBold, fontSize = 10.sp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "\"${prompt.text}\"",
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Recording visualization
        if (state.isRecording) {
            RecordingIndicator(state.progress, state.remainingSeconds)
            Spacer(Modifier.height(16.dp))
        } else if (state.isProcessing) {
            CircularProgressIndicator(color = Color(0xFF3B82F6))
            Spacer(Modifier.height(8.dp))
            Text("Building voice profile...", color = Color(0xFF94A3B8))
            Spacer(Modifier.height(16.dp))
        }

        // Record button
        Button(
            onClick = onStartRecording,
            enabled = state.name.isNotBlank() && !state.isRecording && !state.isProcessing,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.isRecording) Color(0xFFEF4444) else Color(0xFF3B82F6)
            )
        ) {
            Icon(
                if (state.isRecording) Icons.Default.Stop else Icons.Default.Mic,
                contentDescription = null
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    state.isRecording -> "Recording (${state.remainingSeconds}s)..."
                    state.isProcessing -> "Processing..."
                    else -> "Start Guided Recording"
                },
                fontWeight = FontWeight.Bold
            )
        }

        // Result message
        state.resultMessage?.let { msg ->
            Spacer(Modifier.height(14.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (state.success == true) Color(0xFF10B981).copy(alpha = 0.15f)
                    else Color(0xFFEF4444).copy(alpha = 0.15f)
                )
            ) {
                Text(
                    msg,
                    modifier = Modifier.padding(16.dp),
                    color = if (state.success == true) Color(0xFF10B981) else Color(0xFFEF4444),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RecordingIndicator(progress: Float, remainingSeconds: Int) {
    val pulseAnim = rememberInfiniteTransition(label = "pulse")
    val scale by pulseAnim.animateFloat(
        initialValue = 1f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(96.dp)
        ) {
            Surface(
                modifier = Modifier
                    .size(72.dp)
                    .scale(scale),
                shape = CircleShape,
                color = Color(0xFFEF4444).copy(alpha = 0.3f)
            ) {}
            Surface(
                modifier = Modifier.size(54.dp),
                shape = CircleShape,
                color = Color(0xFFEF4444)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "${remainingSeconds}s",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = Color(0xFF3B82F6),
            trackColor = Color(0xFF475569),
            drawStopIndicator = {}
        )
    }
}

data class EnrollUiState(
    val name: String = "",
    val isOwner: Boolean = true,
    val canUnlock: Boolean = true,
    val canOpenApps: Boolean = true,
    val canCall: Boolean = true,
    val canControlDevice: Boolean = true,
    val durationSeconds: Int = 30,
    val isRecording: Boolean = false,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val remainingSeconds: Int = 30,
    val resultMessage: String? = null,
    val success: Boolean? = null
)
