package com.example.voicegate.service

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.voicegate.MainActivity
import com.example.voicegate.db.AuditLogEntity
import com.example.voicegate.db.SettingsStore
import com.example.voicegate.db.VoiceGateDatabase
import com.example.voicegate.engine.*
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.Vad
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class GuardRuntimeState(
    val isRunning: Boolean = false,
    val isListeningForCommand: Boolean = false,
    val isSpeechActive: Boolean = false,
    val statusText: String = "Stopped",
    val liveTranscript: String = "",
    val lastTranscript: String = "",
    val lastAction: String = ""
)

class VoiceGuardService : Service() {

    companion object {
        const val CHANNEL_ID = "voicegate_guard_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.voicegate.START_GUARD"
        const val ACTION_STOP = "com.example.voicegate.STOP_GUARD"
        const val ACTION_RELOAD = "com.example.voicegate.RELOAD_GUARD"

        private val _state = MutableStateFlow(GuardRuntimeState())
        val state = _state.asStateFlow()

        fun start(context: Context) {
            try {
                val intent = Intent(context, VoiceGuardService::class.java).apply { action = ACTION_START }
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                _state.update { it.copy(isRunning = false, statusText = "Start failed: ${e.message}") }
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, VoiceGuardService::class.java).apply { action = ACTION_STOP }
                context.startService(intent)
            } catch (_: Exception) {
                _state.update { it.copy(isRunning = false, statusText = "Stopped") }
            }
        }

        fun reload(context: Context) {
            if (!_state.value.isRunning) return
            try {
                val intent = Intent(context, VoiceGuardService::class.java).apply { action = ACTION_RELOAD }
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listenJob: Job? = null
    private val reloadRequested = AtomicBoolean(false)

    private lateinit var db: VoiceGateDatabase
    private lateinit var settingsStore: SettingsStore
    private lateinit var pipeline: VoiceGatePipeline
    private lateinit var executor: CommandExecutor

    private var whisper: OfflineRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        db = VoiceGateDatabase.getInstance(this)
        settingsStore = SettingsStore(this)
        pipeline = VoiceGatePipeline.getInstance(this)
        executor = CommandExecutor(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                settingsStore.update { it.copy(guardEnabled = false) }
                stopGuard()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                reloadRequested.set(true)
                return START_STICKY
            }
            else -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    _state.update { it.copy(isRunning = false, statusText = "Microphone permission required") }
                    stopSelf()
                    return START_NOT_STICKY
                }
                settingsStore.update { it.copy(guardEnabled = true) }
                if (!startForegroundWithNotification("Listening for wake word...")) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                acquireWakeLock()
                startGuardLoop()
                return START_STICKY
            }
        }
    }

    private fun startForegroundWithNotification(text: String): Boolean {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, VoiceGuardService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AegisVoice Guard Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            _state.update { it.copy(isRunning = false, statusText = "Foreground error: ${e.message}") }
            false
        }
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val openIntent = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val stopIntent = PendingIntent.getService(
                this, 1, Intent(this, VoiceGuardService::class.java).apply { action = ACTION_STOP },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("AegisVoice Guard Active")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(openIntent)
                .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {}
    }

    private fun startGuardLoop() {
        if (listenJob?.isActive == true) return

        listenJob = scope.launch {
            var rec: AudioRecord? = null
            var guardVad: Vad? = null
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val micYielded = AtomicBoolean(false)
            val ownSessionId = AtomicInteger(-1)

            fun isOtherAudioActive(configs: List<AudioRecordingConfiguration>): Boolean {
                val mode = audioManager.mode
                if (mode == AudioManager.MODE_IN_CALL ||
                    mode == AudioManager.MODE_IN_COMMUNICATION ||
                    mode == AudioManager.MODE_RINGTONE
                ) return true
                val own = ownSessionId.get()
                return configs.any { it.clientAudioSessionId != own }
            }

            val recordingCallback = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                    val active = configs ?: emptyList()
                    micYielded.set(isOtherAudioActive(active))
                }
            }

            try {
                _state.update { it.copy(isRunning = true, statusText = "Initializing Whisper & CAM++...") }
                pipeline.init()
                guardVad = ModelManager.createVad(
                    this@VoiceGuardService,
                    threshold = 0.22f,
                    minSpeechDuration = 0.15f,
                    minSilenceDuration = 0.45f
                )
                whisper = ModelManager.createWhisperRecognizer(this@VoiceGuardService)
                audioManager.registerAudioRecordingCallback(recordingCallback, null)

                val chunkSize = 1600 // 100ms
                val floatChunk = FloatArray(chunkSize)
                val shortChunk = ShortArray(chunkSize)
                var isFloat = true
                var wasSpeakingTts = false
                val vadBuf = FloatArray(512)
                var vadCarry = FloatArray(0)

                fun openMicIfNeeded(): Boolean {
                    if (rec != null) return true
                    val created = createAudioRecord() ?: return false
                    rec = created
                    ownSessionId.set(created.audioSessionId)
                    isFloat = created.audioFormat == AudioFormat.ENCODING_PCM_FLOAT
                    created.startRecording()
                    return true
                }

                fun releaseMic() {
                    ownSessionId.set(-1)
                    try { rec?.stop() } catch (_: Exception) {}
                    try { rec?.release() } catch (_: Exception) {}
                    rec = null
                }

                micYielded.set(isOtherAudioActive(audioManager.activeRecordingConfigurations))
                if (!micYielded.get() && !openMicIfNeeded()) {
                    _state.update { it.copy(isRunning = false, statusText = "Microphone unavailable") }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }

                val wakeName = settingsStore.settings.value.wakePhraseList().firstOrNull() ?: "Arise"
                _state.update {
                    it.copy(
                        isRunning = true,
                        isListeningForCommand = false,
                        statusText = if (micYielded.get()) "Paused (mic in use by another app)" else "Listening ($wakeName)"
                    )
                }

                while (isActive) {
                    if (isOtherAudioActive(audioManager.activeRecordingConfigurations)) {
                        micYielded.set(true)
                    } else if (micYielded.get()) {
                        micYielded.set(false)
                    }

                    if (micYielded.get()) {
                        if (rec != null) {
                            releaseMic()
                            guardVad.reset()
                            vadCarry = FloatArray(0)
                            _state.update {
                                it.copy(
                                    isSpeechActive = false,
                                    liveTranscript = "",
                                    statusText = "Paused (mic in use by another app)"
                                )
                            }
                            updateNotification("Paused — another app is using mic")
                        }
                        delay(400L)
                        continue
                    } else if (rec == null) {
                        delay(300L)
                        if (!openMicIfNeeded()) {
                            delay(500L)
                            continue
                        }
                        val w = settingsStore.settings.value.wakePhraseList().firstOrNull() ?: "Arise"
                        _state.update { it.copy(statusText = "Listening ($w)") }
                        updateNotification("Listening ($w)...")
                    }

                    if (reloadRequested.getAndSet(false)) {
                        pipeline.reloadCache()
                        val w = settingsStore.settings.value.wakePhraseList().firstOrNull() ?: "Arise"
                        _state.update { it.copy(statusText = "Listening ($w)") }
                    }

                    val activeRec = rec ?: continue
                    val read = if (isFloat) {
                        activeRec.read(floatChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    } else {
                        activeRec.read(shortChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    }
                    if (read <= 0) continue

                    val rawSamples = if (isFloat) {
                        floatChunk.copyOf(read)
                    } else {
                        FloatArray(read) { shortChunk[it] / 32768f }
                    }

                    // TTS Self-Echo Prevention
                    if (executor.isSpeaking()) {
                        wasSpeakingTts = true
                        continue
                    } else if (wasSpeakingTts) {
                        wasSpeakingTts = false
                        guardVad.reset()
                        vadCarry = FloatArray(0)
                        continue
                    }

                    // Gentle gain boost for normal-volume arm's-length speech
                    val boosted = boostForAsr(rawSamples)

                    // Feed Silero VAD (utterance segmentation)
                    val combinedVad = if (vadCarry.isEmpty()) boosted else vadCarry + boosted
                    var vIdx = 0
                    while (vIdx + 512 <= combinedVad.size) {
                        System.arraycopy(combinedVad, vIdx, vadBuf, 0, 512)
                        guardVad.acceptWaveform(vadBuf)
                        vIdx += 512
                    }
                    vadCarry = if (vIdx < combinedVad.size) {
                        combinedVad.copyOfRange(vIdx, combinedVad.size)
                    } else {
                        FloatArray(0)
                    }

                    val speakingNow = guardVad.isSpeechDetected()
                    if (_state.value.isSpeechActive != speakingNow) {
                        _state.update { it.copy(isSpeechActive = speakingNow) }
                    }

                    // Process each complete speech segment emitted by Silero VAD
                    while (!guardVad.empty()) {
                        val segment = guardVad.front().samples
                        guardVad.pop()
                        if (segment.size >= 8000) { // >= 0.5s speech
                            processSpeechSegment(segment)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isRunning = false,
                        isListeningForCommand = false,
                        statusText = "Guard error: ${e.message ?: "Unknown"}"
                    )
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } finally {
                try { audioManager.unregisterAudioRecordingCallback(recordingCallback) } catch (_: Exception) {}
                try { rec?.stop() } catch (_: Exception) {}
                try { rec?.release() } catch (_: Exception) {}
                try { guardVad?.release() } catch (_: Exception) {}
                try { whisper?.release() } catch (_: Exception) {}
                whisper = null
            }
        }
    }

    private suspend fun processSpeechSegment(segmentSamples: FloatArray) {
        val startNs = System.nanoTime()
        val currentSettings = settingsStore.settings.value
        val wakePhrases = currentSettings.wakePhraseList()
        val wName = wakePhrases.firstOrNull() ?: "Arise"

        _state.update { it.copy(isListeningForCommand = true, statusText = "Verifying & transcribing...") }

        try {
            // 1. Verify Speaker FIRST with CAM++ (~60 ms)
            val verifyResult = pipeline.identify(segmentSamples, ownerThreshold = currentSettings.ownerThreshold)
            val matched = verifyResult.matchedSpeaker

            if ((verifyResult.decision != DecisionEngine.Decision.OWNER &&
                    verifyResult.decision != DecisionEngine.Decision.KNOWN) ||
                matched == null
            ) {
                // Unknown / unverified voice -> silently ignore, skip Whisper!
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val actionSummary = "IGNORED (Unknown voice, score=${String.format("%.2f", verifyResult.score)})"
                db.auditLogDao().insert(
                    AuditLogEntity(
                        wakePhrase = wName,
                        transcript = "(unverified speech)",
                        speaker = "Unknown",
                        decision = verifyResult.decision.name,
                        score = verifyResult.score,
                        actionExecuted = actionSummary,
                        latencyMs = elapsedMs
                    )
                )
                _state.update {
                    it.copy(
                        isListeningForCommand = false,
                        statusText = "Listening ($wName)",
                        lastAction = actionSummary
                    )
                }
                return
            }

            // 2. Transcribe with Offline Whisper tiny.en (~200-350 ms)
            val rec = whisper ?: return
            val stream = rec.createStream()
            val transcript = try {
                stream.acceptWaveform(segmentSamples, 16000)
                rec.decode(stream)
                cleanWhisperText(rec.getResult(stream).text)
            } finally {
                stream.release()
            }

            if (transcript.isBlank()) {
                _state.update { it.copy(isListeningForCommand = false, statusText = "Listening ($wName)") }
                return
            }

            _state.update { it.copy(liveTranscript = transcript) }

            // 3. Check for custom wake phrase (optional unless requireWakePhrase is enabled)
            val matchedWake = findWakePhrase(transcript, wakePhrases)
            if (currentSettings.requireWakePhrase && matchedWake == null) {
                _state.update {
                    it.copy(
                        isListeningForCommand = false,
                        statusText = "Listening ($wName)",
                        lastTranscript = transcript
                    )
                }
                return
            }

            // 4. Parse & Execute Command (ignore casual speech that doesn't match any command)
            val aliases = db.commandAliasDao().getEnabled()
            val cmd = CommandParser.parse(transcript, wakePhrases, aliases)
            if (cmd is VoiceCommand.Unknown) {
                _state.update {
                    it.copy(
                        isListeningForCommand = false,
                        statusText = "Listening ($wName)",
                        lastTranscript = transcript
                    )
                }
                return
            }

            val actionSummary = if (matched.canExecute(cmd)) {
                executor.execute(cmd, currentSettings.ttsFeedback)
            } else {
                "DENIED (${matched.name} lacks permission for ${cmd.label})"
            }

            val totalLatencyMs = (System.nanoTime() - startNs) / 1_000_000L
            db.auditLogDao().insert(
                AuditLogEntity(
                    wakePhrase = matchedWake ?: "(direct)",
                    transcript = transcript,
                    speaker = verifyResult.displayName,
                    decision = verifyResult.decision.name,
                    score = verifyResult.score,
                    actionExecuted = actionSummary,
                    latencyMs = totalLatencyMs
                )
            )

            _state.update {
                it.copy(
                    isListeningForCommand = false,
                    statusText = "Listening ($wName)",
                    lastTranscript = transcript,
                    lastAction = actionSummary
                )
            }
            updateNotification("Last: $actionSummary")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errSummary = "Error: ${e.message ?: "Command failed"}"
            _state.update {
                it.copy(
                    isListeningForCommand = false,
                    statusText = "Listening ($wName)",
                    lastAction = errSummary
                )
            }
            updateNotification(errSummary)
        }
    }

    private fun cleanWhisperText(raw: String): String {
        return raw.replace(Regex("\\[.*?\\]|\\(.*?\\)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun boostForAsr(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return samples
        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        val rms = kotlin.math.sqrt((sumSq / samples.size).toFloat())
        if (rms < 0.002f) return samples
        val gain = (0.08f / rms).coerceIn(1.0f, 4.0f)
        if (gain <= 1.05f) return samples
        return FloatArray(samples.size) { (samples[it] * gain).coerceIn(-0.95f, 0.95f) }
    }

    private fun findWakePhrase(text: String, wakePhrases: List<String>): String? {
        if (text.isBlank()) return null
        val lower = text.lowercase().replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        val noSpace = lower.replace(" ", "")
        val words = lower.split(" ").filter { it.isNotEmpty() }

        for (phrase in wakePhrases) {
            val p = phrase.trim().lowercase().replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
            if (p.isEmpty()) continue
            val pNoSpace = p.replace(" ", "")
            if (lower.contains(p) || noSpace.contains(pNoSpace)) return phrase.trim()

            if (pNoSpace.length >= 4) {
                for (w in words) {
                    if (levenshteinSim(w, pNoSpace) >= 0.78f) return phrase.trim()
                }
                for (i in 0 until words.size - 1) {
                    val bigram = words[i] + words[i + 1]
                    if (levenshteinSim(bigram, pNoSpace) >= 0.80f) return phrase.trim()
                }
            }
        }
        return null
    }

    private fun levenshteinSim(a: String, b: String): Float {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1f
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = i - 1
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return 1f - (dp[b.length].toFloat() / maxLen)
    }

    private fun createAudioRecord(): AudioRecord? {
        val sources = listOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        val encodings = listOf(AudioFormat.ENCODING_PCM_16BIT to false, AudioFormat.ENCODING_PCM_FLOAT to true)
        for ((enc, isFloat) in encodings) {
            val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, enc)
            if (minBuf <= 0) continue
            val bytesPerSample = if (isFloat) 4 else 2
            val bufBytes = maxOf(minBuf * 2, 16000 * bytesPerSample)
            for (src in sources) {
                val rec = AudioRecord(src, 16000, AudioFormat.CHANNEL_IN_MONO, enc, bufBytes)
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            }
        }
        return null
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AegisVoice::GuardWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (settingsStore.settings.value.guardEnabled) {
            try {
                val restartIntent = Intent(applicationContext, VoiceGuardService::class.java).apply {
                    action = ACTION_START
                }
                val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    PendingIntent.getForegroundService(
                        applicationContext,
                        1002,
                        restartIntent,
                        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                    )
                } else {
                    PendingIntent.getService(
                        applicationContext,
                        1002,
                        restartIntent,
                        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                    )
                }
                val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 500L,
                    pi
                )
            } catch (_: Exception) {}
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun stopGuard() {
        listenJob?.cancel()
        listenJob = null
        releaseWakeLock()
        _state.update { it.copy(isRunning = false, isListeningForCommand = false, statusText = "Stopped") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AegisVoice Background Guard",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps AegisVoice listening for your custom wake word"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        listenJob?.cancel()
        scope.cancel()
        executor.release()
        releaseWakeLock()
        _state.update { it.copy(isRunning = false, isListeningForCommand = false, statusText = "Stopped") }
        super.onDestroy()
    }
}
