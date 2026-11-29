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
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream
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

    private var recognizer: OnlineRecognizer? = null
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
            var asrStream: OnlineStream? = null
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
                _state.update { it.copy(isRunning = true, statusText = "Initializing models...") }
                pipeline.init()
                guardVad = ModelManager.createVad(
                    this@VoiceGuardService,
                    threshold = 0.18f,
                    minSpeechDuration = 0.10f
                )
                recognizer = ModelManager.createOnlineRecognizer(
                    this@VoiceGuardService,
                    settingsStore.settings.value.wakePhraseList()
                )
                audioManager.registerAudioRecordingCallback(recordingCallback, null)

                val ringBuffer = AudioRingBuffer(48000) // 3.0s at 16kHz
                val chunkSize = 1600 // 100ms
                val floatChunk = FloatArray(chunkSize)
                val shortChunk = ShortArray(chunkSize)
                var isFloat = true
                var speechHangoverFrames = 0
                var wasSpeechActive = false
                var wasSpeakingTts = false
                val vadBuf = FloatArray(512)
                var vadCarry = FloatArray(0)

                asrStream = recognizer!!.createStream()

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
                    // Yield mic cleanly if a call or another recording app (Camera, WhatsApp, etc.) is active
                    if (isOtherAudioActive(audioManager.activeRecordingConfigurations)) {
                        micYielded.set(true)
                    } else if (micYielded.get()) {
                        micYielded.set(false)
                    }

                    if (micYielded.get()) {
                        if (rec != null) {
                            releaseMic()
                            ringBuffer.clear()
                            guardVad.reset()
                            asrStream?.let { recognizer!!.reset(it) }
                            vadCarry = FloatArray(0)
                            speechHangoverFrames = 0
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
                        val wList = settingsStore.settings.value.wakePhraseList()
                        try {
                            asrStream?.release()
                            recognizer?.release()
                            recognizer = ModelManager.createOnlineRecognizer(this@VoiceGuardService, wList)
                            asrStream = recognizer!!.createStream()
                        } catch (_: Exception) {}
                        val w = wList.firstOrNull() ?: "Arise"
                        _state.update { it.copy(statusText = "Listening ($w)") }
                    }

                    val activeRec = rec ?: continue
                    val read = if (isFloat) {
                        activeRec.read(floatChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    } else {
                        activeRec.read(shortChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    }
                    if (read <= 0) continue

                    val samples = if (isFloat) {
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
                        ringBuffer.clear()
                        guardVad.reset()
                        asrStream?.let { recognizer!!.reset(it) }
                        vadCarry = FloatArray(0)
                        speechHangoverFrames = 0
                        continue
                    }

                    ringBuffer.write(samples, read)

                    // Gentle live gain conditioning for normal-volume arm's-length speech
                    val boosted = boostForAsr(samples)

                    // Stage 0: Silero VAD gate (keeps ASR asleep during silence)
                    val combinedVad = if (vadCarry.isEmpty()) boosted else vadCarry + boosted
                    var vIdx = 0
                    while (vIdx + 512 <= combinedVad.size) {
                        System.arraycopy(combinedVad, vIdx, vadBuf, 0, 512)
                        guardVad.acceptWaveform(vadBuf)
                        while (!guardVad.empty()) guardVad.pop()
                        vIdx += 512
                    }
                    vadCarry = if (vIdx < combinedVad.size) {
                        combinedVad.copyOfRange(vIdx, combinedVad.size)
                    } else {
                        FloatArray(0)
                    }

                    if (guardVad.isSpeechDetected()) {
                        speechHangoverFrames = 16 // 1.6s hangover
                    } else if (speechHangoverFrames > 0) {
                        speechHangoverFrames--
                    }

                    val speechNow = speechHangoverFrames > 0
                    if (_state.value.isSpeechActive != speechNow) {
                        _state.update { it.copy(isSpeechActive = speechNow) }
                    }

                    if (!speechNow) {
                        wasSpeechActive = false
                        asrStream?.let { recognizer!!.reset(it) }
                        if (_state.value.liveTranscript.isNotEmpty()) {
                            _state.update { it.copy(liveTranscript = "") }
                        }
                        continue
                    }

                    // Stage 1: Streaming ASR watches speech for custom wake phrase
                    val asr = recognizer!!
                    val activeAsrStream = asrStream ?: continue
                    if (!wasSpeechActive) {
                        wasSpeechActive = true
                        // Feed 0.8s pre-roll so the start of the wake word is never chopped off
                        val preRoll = ringBuffer.snapshotLast(12800)
                        if (preRoll.size > read) {
                            val preSlice = boostForAsr(preRoll.copyOfRange(0, preRoll.size - read))
                            activeAsrStream.acceptWaveform(preSlice, 16000)
                            while (asr.isReady(activeAsrStream)) asr.decode(activeAsrStream)
                        }
                    }

                    activeAsrStream.acceptWaveform(boosted, 16000)
                    while (asr.isReady(activeAsrStream)) asr.decode(activeAsrStream)

                    val partialText = asr.getResult(activeAsrStream).text.trim()
                    if (partialText != _state.value.liveTranscript) {
                        _state.update { it.copy(liveTranscript = partialText) }
                    }
                    val matchedWake = findWakePhrase(partialText, settingsStore.settings.value.wakePhraseList())

                    if (matchedWake != null) {
                        // Stage 2: Wake phrase heard! Finish capturing command until endpoint, then verify Owner
                        handleWakeTriggered(
                            wakePhrase = matchedWake,
                            initialTranscript = partialText,
                            asrStream = activeAsrStream,
                            ringBuffer = ringBuffer,
                            rec = activeRec,
                            isFloat = isFloat
                        )
                        asr.reset(activeAsrStream)
                        ringBuffer.clear()
                        guardVad.reset()
                        vadCarry = FloatArray(0)
                        speechHangoverFrames = 0
                        wasSpeechActive = false
                    } else if (asr.isEndpoint(activeAsrStream)) {
                        asr.reset(activeAsrStream)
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
                try { asrStream?.release() } catch (_: Exception) {}
                try { guardVad?.release() } catch (_: Exception) {}
                try { recognizer?.release() } catch (_: Exception) {}
                recognizer = null
            }
        }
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

            // Fuzzy single-word / bigram match for ASR variations (e.g. "arises"->"arise", "alfa"->"alpha")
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

    private suspend fun handleWakeTriggered(
        wakePhrase: String,
        initialTranscript: String,
        asrStream: OnlineStream,
        ringBuffer: AudioRingBuffer,
        rec: AudioRecord,
        isFloat: Boolean
    ) {
        val startNs = System.nanoTime()
        _state.update {
            it.copy(isListeningForCommand = true, statusText = "Wake: \"$wakePhrase\" — listening...")
        }
        updateNotification("Heard \"$wakePhrase\" — listening for command...")

        val asr = recognizer ?: return
        val currentSettings = settingsStore.settings.value

        try {
            val commandChunks = mutableListOf<FloatArray>()
            val chunkSize = 1600
            val floatChunk = FloatArray(chunkSize)
            val shortChunk = ShortArray(chunkSize)
            val maxChunks = 25 // up to 2.5s more for command

            if (!asr.isEndpoint(asrStream)) {
                for (i in 0 until maxChunks) {
                    val read = if (isFloat) {
                        rec.read(floatChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    } else {
                        rec.read(shortChunk, 0, chunkSize, AudioRecord.READ_BLOCKING)
                    }
                    if (read <= 0) break

                    val chunk = if (isFloat) {
                        floatChunk.copyOf(read)
                    } else {
                        FloatArray(read) { shortChunk[it] / 32768f }
                    }
                    commandChunks.add(chunk)
                    asrStream.acceptWaveform(chunk, 16000)
                    while (asr.isReady(asrStream)) asr.decode(asrStream)

                    if (asr.isEndpoint(asrStream) && i >= 4) {
                        break
                    }
                }
            }

            val transcript = asr.getResult(asrStream).text.trim().ifEmpty { initialTranscript }

            // Combine ring buffer (2.5s wake audio) + command audio for CAM++ speaker verification
            val wakeAudio = ringBuffer.snapshotLast(40000)
            val totalSize = wakeAudio.size + commandChunks.sumOf { it.size }
            val verifyAudio = FloatArray(totalSize)
            System.arraycopy(wakeAudio, 0, verifyAudio, 0, wakeAudio.size)
            var offset = wakeAudio.size
            for (c in commandChunks) {
                System.arraycopy(c, 0, verifyAudio, offset, c.size)
                offset += c.size
            }

            val verifyResult = pipeline.identify(verifyAudio, ownerThreshold = currentSettings.ownerThreshold)
            val totalLatencyMs = (System.nanoTime() - startNs) / 1_000_000L

            val matched = verifyResult.matchedSpeaker
            val actionSummary = if (
                (verifyResult.decision == DecisionEngine.Decision.OWNER ||
                    verifyResult.decision == DecisionEngine.Decision.KNOWN) &&
                matched != null
            ) {
                val aliases = db.commandAliasDao().getEnabled()
                val cmd = CommandParser.parse(transcript, currentSettings.wakePhraseList(), aliases)
                if (matched.canExecute(cmd)) {
                    executor.execute(cmd, currentSettings.ttsFeedback)
                } else {
                    "DENIED (${matched.name} lacks permission for ${cmd.label})"
                }
            } else {
                "IGNORED (Unknown voice, score=${String.format("%.2f", verifyResult.score)})"
            }

            db.auditLogDao().insert(
                AuditLogEntity(
                    wakePhrase = wakePhrase,
                    transcript = transcript.ifEmpty { wakePhrase },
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
                    statusText = "Listening (${currentSettings.wakePhraseList().firstOrNull() ?: "Arise"})",
                    lastTranscript = transcript.ifEmpty { wakePhrase },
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
                    statusText = "Listening (${currentSettings.wakePhraseList().firstOrNull() ?: "Arise"})",
                    lastAction = errSummary
                )
            }
            updateNotification(errSummary)
        }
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
        // Survive swipe-away from Recent Apps by scheduling an immediate foreground restart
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
