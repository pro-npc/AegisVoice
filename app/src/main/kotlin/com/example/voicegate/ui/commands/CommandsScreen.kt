package com.example.voicegate.ui.commands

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
import com.example.voicegate.db.CommandAliasEntity
import com.example.voicegate.db.VoiceGateSettings
import com.example.voicegate.engine.ActionTypes

@Composable
fun CommandsScreen(
    settings: VoiceGateSettings,
    aliases: List<CommandAliasEntity>,
    onSaveWakePhrases: (String) -> Unit,
    onToggleRequireWake: (Boolean) -> Unit,
    onAddAlias: (String, String, String) -> Unit,
    onToggleAlias: (Int, Boolean) -> Unit,
    onDeleteAlias: (Int) -> Unit
) {
    var wakeText by remember(settings.wakePhrases) { mutableStateOf(settings.wakePhrases) }
    var showAddDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1120), Color(0xFF1E293B))))
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Wake Word & Commands", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            Text("Customize agent name and voice shortcuts", fontSize = 12.sp, color = Color(0xFF94A3B8))
        }

        // Custom Wake Phrases Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Custom Wake Phrases", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Separate multiple wake names with commas (e.g. Arise, Alpha, Arise Alpha).",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = wakeText,
                        onValueChange = { wakeText = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF3B82F6),
                            unfocusedBorderColor = Color(0xFF475569)
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Require Wake Word", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                if (settings.requireWakePhrase) "Must say wake word before command"
                                else "Optional: say \"open WhatsApp\" directly or \"Alpha open WhatsApp\"",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(checked = settings.requireWakePhrase, onCheckedChange = onToggleRequireWake)
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { onSaveWakePhrases(wakeText) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Apply Wake Words")
                    }
                }
            }
        }

        // Custom Aliases Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Custom Voice Shortcuts", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                FilledTonalButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
        }

        if (aliases.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.6f))
                ) {
                    Text(
                        "No custom shortcuts yet. Tap + Add to map phrases like \"open videos\" -> Open YouTube.",
                        modifier = Modifier.padding(16.dp),
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            items(aliases, key = { it.id }) { alias ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("\"${alias.triggerPhrase}\"", color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                "${alias.actionType}${if (alias.actionPayload.isNotBlank()) " (${alias.actionPayload})" else ""}",
                                color = Color(0xFF3B82F6),
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = alias.enabled,
                            onCheckedChange = { onToggleAlias(alias.id, it) }
                        )
                        IconButton(onClick = { onDeleteAlias(alias.id) }) {
                            Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFEF4444))
                        }
                    }
                }
            }
        }

        // Built-in Commands Reference
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.7f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Built-in Commands", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("• \"Arise\" / \"Unlock phone\" — Verify voice & prompt unlock", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Lock phone\" / \"Sleep\" — Lock screen instantly", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Alpha open YouTube\" — Unlock & open any app", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Alpha call Mom\" — Unlock & call contact/number", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Send message to Rahul saying hello\" — Open WhatsApp chat with message", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Flashlight on/off\", \"Take screenshot\", \"Play / Next\"", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text("• \"Silent\" / \"Vibrate\" / \"Ring\", \"Battery / Time\", \"Timer 5 minutes\"", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }
        }
    }

    if (showAddDialog) {
        AddAliasDialog(
            onDismiss = { showAddDialog = false },
            onSave = { phrase, action, payload ->
                onAddAlias(phrase, action, payload)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun AddAliasDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var phrase by remember { mutableStateOf("") }
    var selectedAction by remember { mutableStateOf(ActionTypes.OPEN_APP) }
    var payload by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Voice Shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text("Spoken Phrase (e.g. \"open videos\")") },
                    singleLine = true
                )
                Text("Action:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ActionTypes.all.forEach { (type, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = selectedAction == type,
                                onClick = { selectedAction = type }
                            )
                            Text(label, fontSize = 12.sp)
                        }
                    }
                }
                if (selectedAction == ActionTypes.OPEN_APP ||
                    selectedAction == ActionTypes.CALL_CONTACT ||
                    selectedAction == ActionTypes.SEND_WHATSAPP
                ) {
                    OutlinedTextField(
                        value = payload,
                        onValueChange = { payload = it },
                        label = {
                            Text(
                                when (selectedAction) {
                                    ActionTypes.OPEN_APP -> "App Name"
                                    ActionTypes.SEND_WHATSAPP -> "Contact: Message (e.g. Mom: On my way)"
                                    else -> "Contact or Number"
                                }
                            )
                        },
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            val needsPayload = selectedAction == ActionTypes.OPEN_APP ||
                selectedAction == ActionTypes.CALL_CONTACT ||
                selectedAction == ActionTypes.SEND_WHATSAPP
            Button(
                onClick = { onSave(phrase, selectedAction, payload) },
                enabled = phrase.isNotBlank() && (!needsPayload || payload.isNotBlank())
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
