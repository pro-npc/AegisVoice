package com.example.voicegate.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.example.voicegate.db.AuditLogEntity
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun LogsScreen(
    auditLogs: List<AuditLogEntity>,
    onClearLogs: () -> Unit
) {
    var filter by remember { mutableStateOf("ALL") }

    val filteredLogs = remember(auditLogs, filter) {
        when (filter) {
            "ALLOWED" -> auditLogs.filter {
                (it.decision == "OWNER" || it.decision == "KNOWN") &&
                    !it.actionExecuted.startsWith("DENIED")
            }
            "BLOCKED" -> auditLogs.filter {
                it.decision == "UNKNOWN" || it.decision == "UNCERTAIN" ||
                    it.actionExecuted.startsWith("DENIED") ||
                    it.actionExecuted.startsWith("IGNORED")
            }
            else -> auditLogs
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1120), Color(0xFF1E293B))))
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Command Logs", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text("User identity & executed/ignored commands", fontSize = 12.sp, color = Color(0xFF94A3B8))
                }
                if (auditLogs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) {
                        Text("Clear", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to "All (${auditLogs.size})", "ALLOWED" to "Executed", "BLOCKED" to "Ignored / Denied").forEach { (key, label) ->
                    FilterChip(
                        selected = filter == key,
                        onClick = { filter = key },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.7f))
                ) {
                    Text(
                        "No command logs recorded yet.",
                        modifier = Modifier.padding(20.dp),
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            items(filteredLogs, key = { it.id }) { log ->
                LogDetailCard(log)
            }
        }
    }
}

@Composable
private fun LogDetailCard(log: AuditLogEntity) {
    val isAllowed = (log.decision == "OWNER" || log.decision == "KNOWN") &&
        !log.actionExecuted.startsWith("DENIED")
    val accent = when {
        log.decision == "OWNER" && isAllowed -> Color(0xFF10B981)
        log.decision == "KNOWN" && isAllowed -> Color(0xFFF59E0B)
        else -> Color(0xFFEF4444)
    }
    val timeStr = remember(log.timestamp) {
        SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (isAllowed) Icons.Default.VerifiedUser else Icons.Default.Block,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        log.speaker,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        color = accent.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            log.decision,
                            color = accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(timeStr, color = Color(0xFF64748B), fontSize = 11.sp)
            }

            Text(
                "Command: \"${log.transcript}\"",
                color = Color(0xFFE2E8F0),
                fontSize = 13.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    log.actionExecuted,
                    color = accent,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "score ${String.format("%.2f", log.score)} • ${log.latencyMs}ms",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )
            }
        }
    }
}
