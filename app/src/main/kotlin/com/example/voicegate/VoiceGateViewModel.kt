package com.example.voicegate

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.voicegate.db.*
import com.example.voicegate.engine.AppUpdater
import com.example.voicegate.engine.AudioRecorder
import com.example.voicegate.engine.DecisionEngine
import com.example.voicegate.engine.UpdateInfo
import com.example.voicegate.engine.VoiceGatePipeline
import com.example.voicegate.service.VoiceGuardService
import com.example.voicegate.ui.enroll.EnrollUiState
import com.example.voicegate.ui.identify.IdentifyUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class VoiceGateViewModel(app: Application) : AndroidViewModel(app) {

    private val db = VoiceGateDatabase.getInstance(app)
    private val settingsStore = SettingsStore(app)
    private val pipeline = VoiceGatePipeline.getInstance(app)
    private val recorder = AudioRecorder()

    val settings = settingsStore.settings
    val guardState = VoiceGuardService.state

    val speakers: StateFlow<List<SpeakerEntity>> = db.speakerDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sampleCounts: StateFlow<Map<Int, Int>> = db.centroidDao().observeAll()
        .map { list -> list.associate { it.speakerId to it.nEmbeddings } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val aliases: StateFlow<List<CommandAliasEntity>> = db.commandAliasDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = db.auditLogDao().observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _enrollState = MutableStateFlow(EnrollUiState())
    val enrollState = _enrollState.asStateFlow()

    private val _identifyState = MutableStateFlow(IdentifyUiState())
    val identifyState = _identifyState.asStateFlow()

    private val _initStatus = MutableStateFlow("Loading models...")
    val initStatus = _initStatus.asStateFlow()
    private val _isReady = MutableStateFlow(false)
    val isReady = _isReady.asStateFlow()

    data class UpdateUiState(
        val currentVersion: String = "",
        val isChecking: Boolean = false,
        val isDownloading: Boolean = false,
        val downloadProgress: Float = 0f,
        val updateInfo: UpdateInfo? = null,
        val statusMessage: String? = null
    )

    private val _updateState = MutableStateFlow(UpdateUiState(currentVersion = AppUpdater.getCurrentVersion(app)))
    val updateState = _updateState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                pipeline.init()
                _initStatus.value = "Ready"
                _isReady.value = true
                if (settingsStore.settings.value.guardEnabled && !VoiceGuardService.state.value.isRunning) {
                    VoiceGuardService.start(app)
                }
            } catch (e: Exception) {
                _initStatus.value = "Error: ${e.message}"
            }
        }
    }

    // --- Guard Service ---
    fun toggleGuard() {
        val ctx = getApplication<Application>()
        if (guardState.value.isRunning) {
            VoiceGuardService.stop(ctx)
        } else {
            VoiceGuardService.start(ctx)
        }
    }

    // --- Settings ---
    fun updateWakePhrases(phrases: String) {
        settingsStore.update { it.copy(wakePhrases = phrases) }
        VoiceGuardService.reload(getApplication())
    }

    fun toggleRequireWakePhrase(require: Boolean) {
        settingsStore.update { it.copy(requireWakePhrase = require) }
    }

    fun updateOwnerThreshold(threshold: Float) {
        settingsStore.update { it.copy(ownerThreshold = threshold) }
    }

    fun toggleTts(enabled: Boolean) {
        settingsStore.update { it.copy(ttsFeedback = enabled) }
    }

    fun toggleAutoStart(enabled: Boolean) {
        settingsStore.update { it.copy(autoStartOnBoot = enabled) }
    }

    // --- Custom Command Aliases ---
    fun addAlias(triggerPhrase: String, actionType: String, payload: String) {
        if (triggerPhrase.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.commandAliasDao().insert(
                CommandAliasEntity(
                    triggerPhrase = triggerPhrase.trim(),
                    actionType = actionType,
                    actionPayload = payload.trim()
                )
            )
        }
    }

    fun toggleAlias(id: Int, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            db.commandAliasDao().setEnabled(id, enabled)
        }
    }

    fun deleteAlias(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            db.commandAliasDao().delete(id)
        }
    }

    fun clearLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            db.auditLogDao().clear()
        }
    }

    fun deleteSpeaker(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            pipeline.deleteSpeaker(name)
            VoiceGuardService.reload(getApplication())
        }
    }

    fun moveSpeakerPriority(speakerId: Int, moveUp: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            pipeline.moveSpeakerPriority(speakerId, moveUp)
            VoiceGuardService.reload(getApplication())
        }
    }

    fun updateSpeakerPermissions(
        speakerId: Int,
        canUnlock: Boolean,
        canOpenApps: Boolean,
        canCall: Boolean,
        canControlDevice: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            pipeline.updateSpeakerPermissions(speakerId, canUnlock, canOpenApps, canCall, canControlDevice)
            VoiceGuardService.reload(getApplication())
        }
    }

    // --- Enroll ---
    fun updateEnrollName(name: String) {
        _enrollState.update { it.copy(name = name) }
    }

    fun updateEnrollOwner(isOwner: Boolean) {
        _enrollState.update {
            it.copy(
                isOwner = isOwner,
                canUnlock = isOwner,
                canOpenApps = isOwner,
                canCall = isOwner,
                canControlDevice = true
            )
        }
    }

    fun updateEnrollPermissions(updated: EnrollUiState) {
        _enrollState.value = updated
    }

    fun updateEnrollDuration(seconds: Int) {
        _enrollState.update { it.copy(durationSeconds = seconds, remainingSeconds = seconds) }
    }

    fun startEnrollRecording() {
        val state = _enrollState.value
        if (state.name.isBlank() || state.isRecording || state.isProcessing) return

        viewModelScope.launch {
            _enrollState.update {
                it.copy(
                    isRecording = true,
                    isProcessing = false,
                    progress = 0f,
                    remainingSeconds = it.durationSeconds,
                    resultMessage = null,
                    success = null
                )
            }

            try {
                val audio = recorder.recordFixed(state.durationSeconds) { progress ->
                    val remaining = ((1f - progress) * state.durationSeconds).toInt()
                    _enrollState.update { it.copy(progress = progress, remainingSeconds = remaining) }
                }

                _enrollState.update { it.copy(isRecording = false, isProcessing = true) }

                val result = pipeline.enroll(
                    name = state.name,
                    isOwner = state.isOwner,
                    audio = audio,
                    canUnlock = state.canUnlock,
                    canOpenApps = state.canOpenApps,
                    canCall = state.canCall,
                    canControlDevice = state.canControlDevice
                )
                VoiceGuardService.reload(getApplication())

                _enrollState.update {
                    it.copy(
                        isProcessing = false,
                        resultMessage = result.message,
                        success = result.success
                    )
                }
            } catch (e: Exception) {
                _enrollState.update {
                    it.copy(
                        isRecording = false,
                        isProcessing = false,
                        resultMessage = "Error: ${e.message}",
                        success = false
                    )
                }
            }
        }
    }

    // --- Identify Test ---
    fun startIdentifyRecording() {
        if (_identifyState.value.isRecording || _identifyState.value.isProcessing) return

        viewModelScope.launch {
            _identifyState.update {
                it.copy(isRecording = true, isProcessing = false, progress = 0f, remainingSeconds = 5, result = null)
            }

            try {
                val audio = recorder.recordFixed(5) { progress ->
                    val remaining = ((1f - progress) * 5).toInt()
                    _identifyState.update { it.copy(progress = progress, remainingSeconds = remaining) }
                }

                _identifyState.update { it.copy(isRecording = false, isProcessing = true) }

                val result = pipeline.identify(audio, ownerThreshold = settings.value.ownerThreshold)

                _identifyState.update { it.copy(isProcessing = false, result = result) }
            } catch (e: Exception) {
                _identifyState.update {
                    it.copy(
                        isRecording = false,
                        isProcessing = false,
                        result = DecisionEngine.Result("Error", false, 0f, 0f, DecisionEngine.Decision.UNKNOWN)
                    )
                }
            }
        }
    }

    fun resetEnrollState() {
        _enrollState.value = EnrollUiState()
    }

    fun prepareTrainMore(speaker: SpeakerEntity) {
        _enrollState.value = EnrollUiState(
            name = speaker.name,
            isOwner = speaker.isOwner,
            canUnlock = speaker.canUnlock,
            canOpenApps = speaker.canOpenApps,
            canCall = speaker.canCall,
            canControlDevice = speaker.canControlDevice
        )
    }

    fun resetIdentifyState() {
        _identifyState.value = IdentifyUiState()
    }

    // --- App Updates ---
    fun checkForUpdates() {
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, statusMessage = "Checking GitHub Releases...") }
            try {
                val info = AppUpdater.checkForUpdate(getApplication())
                val msg = if (info.isUpdateAvailable) {
                    "Update available: v${info.latestVersion}"
                } else {
                    "You are on the latest version (v${info.currentVersion})"
                }
                _updateState.update { it.copy(isChecking = false, updateInfo = info, statusMessage = msg) }
            } catch (e: Exception) {
                _updateState.update { it.copy(isChecking = false, statusMessage = "Check failed: ${e.message}") }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val url = _updateState.value.updateInfo?.downloadUrl ?: return
        if (_updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(isDownloading = true, downloadProgress = 0f, statusMessage = "Downloading update...") }
            try {
                val resultMsg = AppUpdater.downloadAndInstall(getApplication(), url) { progress ->
                    _updateState.update { it.copy(downloadProgress = progress) }
                }
                _updateState.update { it.copy(isDownloading = false, statusMessage = resultMsg) }
            } catch (e: Exception) {
                _updateState.update { it.copy(isDownloading = false, statusMessage = "Download failed: ${e.message}") }
            }
        }
    }
}
