package com.example.voicegate.ui.identify

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.voicegate.engine.DecisionEngine

@Composable
fun IdentifyScreen(
    state: IdentifyUiState,
    onStartRecording: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                )
            )
            .padding(24.dp),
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
            Text("Identify Speaker", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }

        Spacer(Modifier.height(24.dp))

        Text(
            "Record a 5-second voice sample to test against enrolled profiles.",
            color = Color(0xFF94A3B8),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(32.dp))

        // Recording visualization
        if (state.isRecording) {
            RecordingIndicator(state.progress, state.remainingSeconds)
        } else if (state.isProcessing) {
            CircularProgressIndicator(color = Color(0xFF3B82F6))
            Spacer(Modifier.height(8.dp))
            Text("Analyzing voice...", color = Color(0xFF94A3B8))
        }

        Spacer(Modifier.height(24.dp))

        // Record button
        Button(
            onClick = onStartRecording,
            enabled = !state.isRecording && !state.isProcessing,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.isRecording) Color(0xFFEF4444) else Color(0xFF10B981)
            )
        ) {
            Icon(
                if (state.isRecording) Icons.Default.Stop else Icons.Default.Mic,
                contentDescription = null
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    state.isRecording -> "Recording..."
                    state.isProcessing -> "Analyzing..."
                    else -> "Record 5s Sample"
                },
                fontWeight = FontWeight.Bold
            )
        }

        // Result
        state.result?.let { result ->
            Spacer(Modifier.height(32.dp))
            ResultCard(result)
        }
    }
}

@Composable
private fun ResultCard(result: DecisionEngine.Result) {
    val (borderColor, bgColor) = when (result.decision) {
        DecisionEngine.Decision.OWNER -> Color(0xFF10B981) to Color(0xFF10B981).copy(alpha = 0.1f)
        DecisionEngine.Decision.KNOWN -> Color(0xFFF59E0B) to Color(0xFFF59E0B).copy(alpha = 0.1f)
        DecisionEngine.Decision.UNCERTAIN -> Color(0xFF8B5CF6) to Color(0xFF8B5CF6).copy(alpha = 0.1f)
        DecisionEngine.Decision.UNKNOWN -> Color(0xFFEF4444) to Color(0xFFEF4444).copy(alpha = 0.1f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(2.dp, borderColor, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Decision badge
            Text(
                result.decision.name,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                color = borderColor
            )

            Spacer(Modifier.height(12.dp))

            // Icon
            val icon = when (result.decision) {
                DecisionEngine.Decision.OWNER -> Icons.Default.VerifiedUser
                DecisionEngine.Decision.KNOWN -> Icons.Default.Person
                DecisionEngine.Decision.UNCERTAIN -> Icons.AutoMirrored.Filled.Help
                DecisionEngine.Decision.UNKNOWN -> Icons.Default.Block
            }
            Icon(icon, contentDescription = null, tint = borderColor, modifier = Modifier.size(48.dp))

            Spacer(Modifier.height(16.dp))

            // Speaker name
            Text(
                "Speaker: ${result.displayName}",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(Modifier.height(16.dp))

            // Scores
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                ScoreBadge("Score", result.score)
                ScoreBadge("Margin", result.margin)
            }

            if (result.latencyMs > 0L || result.speechSeconds > 0f) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "${result.latencyMs} ms  •  ${String.format("%.1f", result.speechSeconds)}s speech",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun ScoreBadge(label: String, value: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp)
        Text(
            String.format("%.3f", value),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun RecordingIndicator(progress: Float, remainingSeconds: Int) {
    val pulseAnim = rememberInfiniteTransition(label = "pulse")
    val scale by pulseAnim.animateFloat(
        initialValue = 1f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(120.dp)) {
            Surface(
                modifier = Modifier.size(80.dp).scale(scale),
                shape = CircleShape,
                color = Color(0xFFEF4444).copy(alpha = 0.3f)
            ) {}
            Surface(
                modifier = Modifier.size(60.dp),
                shape = CircleShape,
                color = Color(0xFFEF4444)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("${remainingSeconds}s", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = Color(0xFF10B981),
            trackColor = Color(0xFF475569),
            drawStopIndicator = {}
        )
        Spacer(Modifier.height(8.dp))
        Text("Speak naturally...", color = Color(0xFF94A3B8), fontSize = 13.sp)
    }
}

data class IdentifyUiState(
    val isRecording: Boolean = false,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val remainingSeconds: Int = 5,
    val result: DecisionEngine.Result? = null
)
