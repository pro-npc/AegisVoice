package com.example.voicegate.engine

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.example.voicegate.UnlockAndExecuteActivity
import com.example.voicegate.service.VoiceGateAccessibilityService
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean

class CommandExecutor(private val context: Context) {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private val speakingFlag = AtomicBoolean(false)
    @Volatile
    private var speakingDeadlineMs = 0L
    private var torchState = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        speakingFlag.set(true)
                        speakingDeadlineMs = System.currentTimeMillis() + 3500L
                    }
                    override fun onDone(utteranceId: String?) {
                        speakingFlag.set(false)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        speakingFlag.set(false)
                    }
                })
                ttsReady = true
            }
        }
    }

    fun isSpeaking(): Boolean {
        if (!speakingFlag.get()) return false
        if (System.currentTimeMillis() > speakingDeadlineMs) {
            speakingFlag.set(false)
            return false
        }
        return true
    }

    fun speak(text: String, enabled: Boolean) {
        if (enabled && ttsReady) {
            speakingFlag.set(true)
            speakingDeadlineMs = System.currentTimeMillis() + 3500L
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vg_tts")
        }
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    /**
     * Executes a verified owner command.
     * If device is locked and command requires unlock, launches UnlockAndExecuteActivity
     * which triggers KeyguardManager.requestDismissKeyguard() and runs the action on unlock.
     */
    fun execute(command: VoiceCommand, ttsEnabled: Boolean): String {
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isLocked = keyguard.isKeyguardLocked

        if (isLocked && command.requiresUnlock) {
            // Queue command on lock-screen companion activity
            return try {
                UnlockAndExecuteActivity.pendingCommand = command
                val intent = Intent(context, UnlockAndExecuteActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra("command_label", command.label)
                }
                context.startActivity(intent)
                if (command is VoiceCommand.Unlock) {
                    speak("Voice verified. Unlocking.", ttsEnabled)
                    "Voice verified — requesting unlock"
                } else {
                    speak("Voice verified. Unlock to ${command.label}", ttsEnabled)
                    "Queued until unlock: ${command.label}"
                }
            } catch (e: Exception) {
                UnlockAndExecuteActivity.pendingCommand = null
                "Unlock prompt failed: ${e.message}"
            }
        }

        return executeImmediate(command, ttsEnabled)
    }

    fun executeImmediate(command: VoiceCommand, ttsEnabled: Boolean): String {
        return when (command) {
            is VoiceCommand.Unlock -> {
                // Already unlocked!
                speak("Already unlocked", ttsEnabled)
                "Already unlocked"
            }

            is VoiceCommand.LockScreen -> {
                val acc = VoiceGateAccessibilityService.instance
                if (acc != null && acc.lockScreen()) {
                    "Screen locked"
                } else {
                    speak("Enable Accessibility permission to lock screen", ttsEnabled)
                    "Accessibility service not enabled"
                }
            }

            is VoiceCommand.TakeScreenshot -> {
                val acc = VoiceGateAccessibilityService.instance
                if (acc != null && acc.takeScreenshot()) {
                    "Screenshot taken"
                } else {
                    "Accessibility service not enabled"
                }
            }

            is VoiceCommand.OpenApp -> launchApp(command.appQuery, ttsEnabled)

            is VoiceCommand.CallContact -> callContactOrNumber(command.target, ttsEnabled)

            is VoiceCommand.SendWhatsApp -> sendWhatsAppMessage(command.target, command.message, ttsEnabled)

            is VoiceCommand.Flashlight -> setFlashlight(command.on, ttsEnabled)

            is VoiceCommand.MediaPlayPause -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Toggled media")
            is VoiceCommand.MediaNext -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Next track")
            is VoiceCommand.MediaPrev -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous track")

            is VoiceCommand.RingerMode -> setRingerMode(command.mode, ttsEnabled)

            is VoiceCommand.ReadStatus -> readStatus(ttsEnabled)

            is VoiceCommand.SetTimer -> setTimer(command.seconds, ttsEnabled)

            is VoiceCommand.Unknown -> "Ignored: ${command.rawText}"
        }
    }

    private fun launchApp(query: String, ttsEnabled: Boolean): String {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val q = query.lowercase().trim()

        val bestMatch = apps.map { info ->
            val label = info.loadLabel(pm).toString()
            info to fuzzyScore(q, label)
        }.filter { it.second >= 0.65f }
            .maxByOrNull { it.second }
            ?.first

        if (bestMatch != null) {
            return try {
                val launchIntent = pm.getLaunchIntentForPackage(bestMatch.activityInfo.packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                    val appName = bestMatch.loadLabel(pm).toString()
                    speak("Opening $appName", ttsEnabled)
                    "Opened $appName"
                } else {
                    "Cannot launch $query"
                }
            } catch (e: Exception) {
                "Failed to open $query: ${e.message}"
            }
        }
        speak("App $query not found", ttsEnabled)
        return "App not found: $query"
    }

    private data class ContactMatch(val number: String, val score: Float)

    private fun callContactOrNumber(target: String, ttsEnabled: Boolean): String {
        val digitsOnly = target.replace(Regex("[^0-9+]"), "")
        val match: ContactMatch? = if (digitsOnly.length >= 3 && target.none { it.isLetter() }) {
            ContactMatch(digitsOnly, 1.0f)
        } else {
            lookupContactNumber(target)
        }

        if (match == null) {
            speak("Contact $target not found", ttsEnabled)
            return "Contact not found: $target"
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        // Safe call guard: direct ACTION_CALL only for high-confidence matches (>= 0.82);
        // uncertain fuzzy matches (0.68..0.81) open pre-filled dialer (ACTION_DIAL) for 1-tap confirmation.
        val directCall = hasCallPerm && match.score >= 0.82f
        val action = if (directCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return try {
            val intent = Intent(action, Uri.parse("tel:${match.number}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (directCall) {
                speak("Calling $target", ttsEnabled)
                "Calling $target (${match.number})"
            } else {
                speak("Confirm call to $target", ttsEnabled)
                "Dialer ready: $target (${match.number})"
            }
        } catch (e: Exception) {
            "Call failed: ${e.message}"
        }
    }

    private fun sendWhatsAppMessage(target: String, message: String, ttsEnabled: Boolean): String {
        val digitsOnly = target.replace(Regex("[^0-9+]"), "")
        val number: String? = if (digitsOnly.length >= 3 && target.none { it.isLetter() }) {
            digitsOnly
        } else {
            lookupContactNumber(target)?.number
        }

        if (number == null) {
            speak("Contact $target not found", ttsEnabled)
            return "Contact not found: $target"
        }

        val cleanPhone = number.replace(Regex("[^0-9]"), "")
        val waPackage = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        } ?: return "WhatsApp is not installed"

        return try {
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$cleanPhone&text=${Uri.encode(message)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(waPackage)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            speak("Opening WhatsApp for $target", ttsEnabled)
            "WhatsApp ready for $target: \"$message\""
        } catch (e: Exception) {
            "WhatsApp failed: ${e.message}"
        }
    }

    private fun lookupContactNumber(nameQuery: String): ContactMatch? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) return null

        val q = nameQuery.lowercase().trim()
        val cursor = try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )
        } catch (_: Exception) {
            null
        } ?: return null

        cursor.use {
            var bestMatch: ContactMatch? = null
            while (it.moveToNext()) {
                val name = it.getString(0) ?: continue
                val num = it.getString(1) ?: continue
                val score = fuzzyScore(q, name)
                if (score >= 0.99f) return ContactMatch(num, score)
                if (score >= 0.68f && (bestMatch == null || score > bestMatch.score)) {
                    bestMatch = ContactMatch(num, score)
                }
            }
            return bestMatch
        }
    }

    /**
     * Scores similarity between spoken query and candidate name (0f..1f).
     * Handles exact match, substring/token match, space-stripped match, and Levenshtein edit distance.
     */
    private fun fuzzyScore(query: String, candidateRaw: String): Float {
        val q = query.lowercase().trim()
        val c = candidateRaw.lowercase().trim()
        if (q.isEmpty() || c.isEmpty()) return 0f
        if (c == q) return 1.0f

        val qNoSpace = q.replace(" ", "")
        val cNoSpace = c.replace(" ", "")
        if (cNoSpace == qNoSpace) return 0.98f
        if (c.contains(q) || cNoSpace.contains(qNoSpace)) return 0.90f

        // Compare against full candidate AND individual words (for half names like "Rahul" vs "Rahul Sharma")
        val tokens = c.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var best = levenshteinSimilarity(qNoSpace, cNoSpace)
        for (tok in tokens) {
            val sim = levenshteinSimilarity(qNoSpace, tok)
            if (sim > best) best = sim
        }
        return best
    }

    private fun levenshteinSimilarity(a: String, b: String): Float {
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

    private fun setFlashlight(desired: Boolean?, ttsEnabled: Boolean): String {
        return try {
            val cam = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cam.cameraIdList.firstOrNull { id ->
                cam.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No flash available"

            val next = desired ?: !torchState
            cam.setTorchMode(cameraId, next)
            torchState = next
            val msg = if (next) "Flashlight on" else "Flashlight off"
            speak(msg, ttsEnabled)
            msg
        } catch (e: Exception) {
            "Flashlight error: ${e.message}"
        }
    }

    private fun dispatchMediaKey(keyCode: Int, label: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return label
    }

    private fun setRingerMode(mode: String, ttsEnabled: Boolean): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted && mode == "SILENT") {
            return "Grant Do Not Disturb access for Silent mode"
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.ringerMode = when (mode) {
            "SILENT" -> AudioManager.RINGER_MODE_SILENT
            "VIBRATE" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        speak("Ringer set to ${mode.lowercase()}", ttsEnabled)
        return "Ringer: $mode"
    }

    private fun readStatus(ttsEnabled: Boolean): String {
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val msg = if (pct >= 0) "It is $time, battery is $pct percent." else "It is $time."
        speak(msg, true) // always speak status when explicitly asked
        return msg
    }

    private fun setTimer(seconds: Int, ttsEnabled: Boolean): String {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            speak("Timer set for $seconds seconds", ttsEnabled)
            "Timer set (${seconds}s)"
        } catch (e: Exception) {
            "No timer app available: ${e.message}"
        }
    }
}
