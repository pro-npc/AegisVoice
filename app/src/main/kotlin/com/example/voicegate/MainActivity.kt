package com.example.voicegate

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.voicegate.ui.commands.CommandsScreen
import com.example.voicegate.ui.enroll.EnrollScreen
import com.example.voicegate.ui.home.GuardScreen
import com.example.voicegate.ui.identify.IdentifyScreen
import com.example.voicegate.ui.logs.LogsScreen
import com.example.voicegate.ui.settings.SettingsScreen
import com.example.voicegate.ui.theme.VoiceGateTheme
import com.example.voicegate.ui.voices.VoicesScreen

class MainActivity : ComponentActivity() {

    private var permissionGranted = mutableStateOf(false)

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionGranted.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        permissionGranted.value = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!permissionGranted.value) {
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
        }

        setContent {
            VoiceGateTheme(darkTheme = true) {
                val hasPermission by permissionGranted
                if (hasPermission) {
                    VoiceGateApp()
                } else {
                    PermissionRequest { requestPermission.launch(Manifest.permission.RECORD_AUDIO) }
                }
            }
        }
    }
}

@Composable
fun VoiceGateApp(vm: VoiceGateViewModel = viewModel()) {
    val isReady by vm.isReady.collectAsStateWithLifecycle()
    val initStatus by vm.initStatus.collectAsStateWithLifecycle()
    val speakers by vm.speakers.collectAsStateWithLifecycle()
    val sampleCounts by vm.sampleCounts.collectAsStateWithLifecycle()
    val aliases by vm.aliases.collectAsStateWithLifecycle()
    val auditLogs by vm.auditLogs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val guardState by vm.guardState.collectAsStateWithLifecycle()
    val enrollState by vm.enrollState.collectAsStateWithLifecycle()
    val identifyState by vm.identifyState.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var overlayScreen by remember { mutableStateOf<String?>(null) }

    if (!isReady) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1120)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color(0xFF3B82F6))
                Spacer(Modifier.height(16.dp))
                Text(initStatus, color = Color(0xFF94A3B8), fontSize = 14.sp)
            }
        }
        return
    }

    when (overlayScreen) {
        "enroll" -> {
            EnrollScreen(
                state = enrollState,
                onNameChange = vm::updateEnrollName,
                onOwnerChange = vm::updateEnrollOwner,
                onPermChange = vm::updateEnrollPermissions,
                onDurationChange = vm::updateEnrollDuration,
                onStartRecording = vm::startEnrollRecording,
                onBack = {
                    vm.resetEnrollState()
                    overlayScreen = null
                }
            )
            return
        }
        "identify" -> {
            IdentifyScreen(
                state = identifyState,
                onStartRecording = vm::startIdentifyRecording,
                onBack = { overlayScreen = null }
            )
            return
        }
    }

    Scaffold(
        containerColor = Color(0xFF0B1120),
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0F172A)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Shield, null) },
                    label = { Text("Guard") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Bolt, null) },
                    label = { Text("Commands") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.RecordVoiceOver, null) },
                    label = { Text("Voices") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.History, null) },
                    label = { Text("Logs") }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Default.Settings, null) },
                    label = { Text("Setup") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> GuardScreen(
                    guardState = guardState,
                    enrolledCount = speakers.size,
                    auditLogs = auditLogs,
                    onToggleGuard = vm::toggleGuard,
                    onTestIdentify = {
                        vm.resetIdentifyState()
                        overlayScreen = "identify"
                    },
                    onClearLogs = vm::clearLogs
                )
                1 -> CommandsScreen(
                    settings = settings,
                    aliases = aliases,
                    onSaveWakePhrases = vm::updateWakePhrases,
                    onToggleRequireWake = vm::toggleRequireWakePhrase,
                    onAddAlias = vm::addAlias,
                    onToggleAlias = vm::toggleAlias,
                    onDeleteAlias = vm::deleteAlias
                )
                2 -> VoicesScreen(
                    speakers = speakers,
                    sampleCounts = sampleCounts,
                    settings = settings,
                    onEnrollClick = {
                        vm.resetEnrollState()
                        overlayScreen = "enroll"
                    },
                    onTrainMoreClick = { speaker ->
                        vm.prepareTrainMore(speaker)
                        overlayScreen = "enroll"
                    },
                    onDeleteSpeaker = vm::deleteSpeaker,
                    onMovePriority = vm::moveSpeakerPriority,
                    onUpdatePermissions = vm::updateSpeakerPermissions,
                    onThresholdChange = vm::updateOwnerThreshold
                )
                3 -> LogsScreen(
                    auditLogs = auditLogs,
                    onClearLogs = vm::clearLogs
                )
                4 -> SettingsScreen(
                    settings = settings,
                    updateState = updateState,
                    onToggleTts = vm::toggleTts,
                    onToggleBoot = vm::toggleAutoStart,
                    onCheckUpdate = vm::checkForUpdates,
                    onDownloadUpdate = vm::downloadAndInstallUpdate
                )
            }
        }
    }
}

@Composable
fun PermissionRequest(onRequest: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            Text(
                "Microphone Permission Required",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "VoiceGate needs microphone access to verify your voice and run hands-free commands. Everything runs 100% offline on your device.",
                color = Color(0xFF94A3B8),
                fontSize = 14.sp
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onRequest,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6))
            ) {
                Text("Grant Permission")
            }
        }
    }
}
