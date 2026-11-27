package com.example.voicegate.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(
    onNavigateToEnroll: () -> Unit,
    onNavigateToIdentify: () -> Unit,
    enrolledCount: Int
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
        Spacer(Modifier.height(60.dp))

        // Logo area
        Icon(
            Icons.Default.Shield,
            contentDescription = null,
            tint = Color(0xFF3B82F6),
            modifier = Modifier.size(80.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "VoiceGate",
            fontSize = 36.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )
        Text(
            "Offline Speaker Recognition",
            fontSize = 14.sp,
            color = Color(0xFF94A3B8)
        )

        Spacer(Modifier.height(48.dp))

        // Info card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.8f))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    "How it works",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "1. Enroll your voice with a 30s recording\n" +
                    "2. Test by recording a 5s sample\n" +
                    "3. VoiceGate identifies you vs strangers\n\n" +
                    "Everything runs 100% on-device. No internet needed.",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Enrolled speakers: $enrolledCount",
                    color = Color(0xFF3B82F6),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
        }

        Spacer(Modifier.height(32.dp))

        // Action buttons
        ActionButton(
            text = "Enroll Voice",
            subtitle = "Record a 30s voice sample",
            icon = Icons.Default.RecordVoiceOver,
            color = Color(0xFF3B82F6),
            onClick = onNavigateToEnroll
        )

        Spacer(Modifier.height(16.dp))

        ActionButton(
            text = "Identify Speaker",
            subtitle = "Test a 5s voice sample",
            icon = Icons.Default.Mic,
            color = Color(0xFF10B981),
            onClick = onNavigateToIdentify,
            enabled = enrolledCount > 0
        )

        if (enrolledCount == 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Enroll at least one speaker first",
                color = Color(0xFFEF4444),
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ActionButton(
    text: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color.copy(alpha = if (enabled) 1f else 0.4f))
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f))
        }
    }
}
