package com.example.voicegate.engine

import com.example.voicegate.db.CommandAliasEntity

sealed class VoiceCommand(val label: String, val requiresUnlock: Boolean) {
    data object Unlock : VoiceCommand("Unlock Phone", requiresUnlock = true)
    data object LockScreen : VoiceCommand("Lock Screen", requiresUnlock = false)
    data class OpenApp(val appQuery: String) : VoiceCommand("Open $appQuery", requiresUnlock = true)
    data class CallContact(val target: String) : VoiceCommand("Call $target", requiresUnlock = true)
    data class SendWhatsApp(val target: String, val message: String) : VoiceCommand("WhatsApp $target", requiresUnlock = true)
    data class Flashlight(val on: Boolean?) : VoiceCommand(
        when (on) { true -> "Flashlight On"; false -> "Flashlight Off"; null -> "Toggle Flashlight" },
        requiresUnlock = false
    )
    data object MediaPlayPause : VoiceCommand("Play / Pause Media", requiresUnlock = false)
    data object MediaNext : VoiceCommand("Next Track", requiresUnlock = false)
    data object MediaPrev : VoiceCommand("Previous Track", requiresUnlock = false)
    data object TakeScreenshot : VoiceCommand("Take Screenshot", requiresUnlock = false)
    data class RingerMode(val mode: String) : VoiceCommand("Ringer: $mode", requiresUnlock = false)
    data object ReadStatus : VoiceCommand("Read Time & Battery", requiresUnlock = false)
    data class SetTimer(val seconds: Int) : VoiceCommand("Timer ${seconds}s", requiresUnlock = true)
    data class Unknown(val rawText: String) : VoiceCommand("Unrecognized: $rawText", requiresUnlock = false)
}

object ActionTypes {
    const val UNLOCK = "UNLOCK"
    const val LOCK_SCREEN = "LOCK_SCREEN"
    const val OPEN_APP = "OPEN_APP"
    const val CALL_CONTACT = "CALL_CONTACT"
    const val SEND_WHATSAPP = "SEND_WHATSAPP"
    const val FLASHLIGHT_TOGGLE = "FLASHLIGHT_TOGGLE"
    const val TAKE_SCREENSHOT = "TAKE_SCREENSHOT"
    const val MEDIA_PLAY_PAUSE = "MEDIA_PLAY_PAUSE"
    const val READ_STATUS = "READ_STATUS"

    val all = listOf(
        UNLOCK to "Unlock Phone",
        LOCK_SCREEN to "Lock Screen",
        OPEN_APP to "Open App (payload = app name)",
        CALL_CONTACT to "Call Contact (payload = name/number)",
        SEND_WHATSAPP to "WhatsApp Message (payload = name: message)",
        FLASHLIGHT_TOGGLE to "Toggle Flashlight",
        TAKE_SCREENSHOT to "Take Screenshot",
        MEDIA_PLAY_PAUSE to "Play / Pause Media",
        READ_STATUS to "Read Time & Battery"
    )
}

object CommandParser {

    fun parse(
        rawTranscript: String,
        wakePhrases: List<String>,
        aliases: List<CommandAliasEntity>
    ): VoiceCommand {
        var text = rawTranscript.trim().lowercase()
            .replace(Regex("[^a-z0-9\\s+]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (text.isEmpty()) return VoiceCommand.Unlock

        // Strip leading wake phrase if present (e.g. "arise alpha open youtube" -> "open youtube")
        val sortedWakes = wakePhrases.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .sortedByDescending { it.length }

        for (wake in sortedWakes) {
            if (text == wake) {
                // User only spoke the wake phrase -> check alias or default to Unlock
                val alias = aliases.firstOrNull { it.triggerPhrase.trim().lowercase() == wake }
                return if (alias != null) fromAlias(alias) else VoiceCommand.Unlock
            }
            if (text.startsWith("$wake ")) {
                text = text.removePrefix("$wake ").trim()
                break
            }
        }

        // Strip filler words consistently from spoken text and custom alias triggers
        text = normalizeCommandText(text)

        // 1. Check user-defined custom aliases (longest/most specific first)
        val sortedAliases = aliases.sortedByDescending { normalizeCommandText(it.triggerPhrase).length }
        for (alias in sortedAliases) {
            val trigger = normalizeCommandText(alias.triggerPhrase)
            if (trigger.isNotEmpty() && (text == trigger || text.contains(trigger))) {
                return fromAlias(alias)
            }
        }

        // 2. Built-in intents
        return when {
            text in listOf("unlock", "unlock phone", "unlock device", "wake up", "open phone", "arise") ->
                VoiceCommand.Unlock

            text in listOf("lock", "lock phone", "lock screen", "lock device", "sleep", "screen off") ->
                VoiceCommand.LockScreen

            text.startsWith("open ") || text.startsWith("launch ") || text.startsWith("start ") -> {
                val app = text.removePrefix("open ")
                    .removePrefix("launch ")
                    .removePrefix("start ")
                    .trim()
                if (app.isNotEmpty()) VoiceCommand.OpenApp(app) else VoiceCommand.Unknown(rawTranscript)
            }

            text.startsWith("call ") || text.startsWith("dial ") -> {
                val target = text.removePrefix("call ").removePrefix("dial ").trim()
                if (target.isNotEmpty()) VoiceCommand.CallContact(target) else VoiceCommand.Unknown(rawTranscript)
            }

            text.startsWith("send message to ") ||
                text.startsWith("send whatsapp to ") ||
                text.startsWith("send whatsapp message to ") ||
                text.startsWith("whatsapp ") ||
                text.startsWith("message ") -> {
                parseWhatsAppCommand(text) ?: VoiceCommand.Unknown(rawTranscript)
            }

            text.contains("flashlight on") || text.contains("torch on") -> VoiceCommand.Flashlight(true)
            text.contains("flashlight off") || text.contains("torch off") -> VoiceCommand.Flashlight(false)
            text.contains("flashlight") || text.contains("torch") -> VoiceCommand.Flashlight(null)

            text.contains("screenshot") -> VoiceCommand.TakeScreenshot

            text in listOf("play", "pause", "play music", "pause music", "resume") -> VoiceCommand.MediaPlayPause
            text in listOf("next", "next song", "next track", "skip") -> VoiceCommand.MediaNext
            text in listOf("previous", "previous song", "previous track", "go back") -> VoiceCommand.MediaPrev

            text.contains("silent") || text.contains("mute") -> VoiceCommand.RingerMode("SILENT")
            text.contains("vibrate") -> VoiceCommand.RingerMode("VIBRATE")
            text.contains("ring") || text.contains("unmute") -> VoiceCommand.RingerMode("NORMAL")

            text.contains("time") || text.contains("battery") || text.contains("status") ->
                VoiceCommand.ReadStatus

            text.contains("timer") -> {
                val secs = parseTimerSeconds(text)
                if (secs > 0) VoiceCommand.SetTimer(secs) else VoiceCommand.Unknown(rawTranscript)
            }

            else -> VoiceCommand.Unknown(rawTranscript)
        }
    }

    private fun normalizeCommandText(raw: String): String {
        return raw.trim().lowercase()
            .replace(Regex("[^a-z0-9\\s+]"), " ")
            .replace(Regex("^(please|can you|could you|hey|kindly)\\s+"), "")
            .replace(Regex("\\b(the|my|a)\\s+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parseWhatsAppCommand(text: String): VoiceCommand.SendWhatsApp? {
        val body = text
            .removePrefix("send whatsapp message to ")
            .removePrefix("send message to ")
            .removePrefix("send whatsapp to ")
            .removePrefix("whatsapp ")
            .removePrefix("message ")
            .trim()
        if (body.isEmpty()) return null

        val separators = listOf(" saying ", " that ", " message ", " text ")
        for (sep in separators) {
            val idx = body.indexOf(sep)
            if (idx > 0) {
                val target = body.substring(0, idx).trim()
                val msg = body.substring(idx + sep.length).trim()
                if (target.isNotEmpty() && msg.isNotEmpty()) {
                    return VoiceCommand.SendWhatsApp(target, msg)
                }
            }
        }

        // Fallback: first word is contact name, rest is message (e.g. "whatsapp rahul hello bro")
        val parts = body.split(" ", limit = 2)
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            return VoiceCommand.SendWhatsApp(parts[0].trim(), parts[1].trim())
        }
        return null
    }

    private fun fromAlias(alias: CommandAliasEntity): VoiceCommand = when (alias.actionType) {
        ActionTypes.UNLOCK -> VoiceCommand.Unlock
        ActionTypes.LOCK_SCREEN -> VoiceCommand.LockScreen
        ActionTypes.OPEN_APP -> VoiceCommand.OpenApp(alias.actionPayload)
        ActionTypes.CALL_CONTACT -> VoiceCommand.CallContact(alias.actionPayload)
        ActionTypes.SEND_WHATSAPP -> {
            val parts = alias.actionPayload.split(":", limit = 2)
            if (parts.size == 2) VoiceCommand.SendWhatsApp(parts[0].trim(), parts[1].trim())
            else VoiceCommand.SendWhatsApp(alias.actionPayload.trim(), "")
        }
        ActionTypes.FLASHLIGHT_TOGGLE -> VoiceCommand.Flashlight(null)
        ActionTypes.TAKE_SCREENSHOT -> VoiceCommand.TakeScreenshot
        ActionTypes.MEDIA_PLAY_PAUSE -> VoiceCommand.MediaPlayPause
        ActionTypes.READ_STATUS -> VoiceCommand.ReadStatus
        else -> VoiceCommand.Unknown(alias.triggerPhrase)
    }

    private fun parseTimerSeconds(text: String): Int {
        val match = Regex("(\\d+)\\s*(second|seconds|sec|minute|minutes|min|hour|hours|hr)").find(text)
            ?: return 60
        val value = match.groupValues[1].toIntOrNull() ?: return 60
        val unit = match.groupValues[2]
        return when {
            unit.startsWith("hour") || unit.startsWith("hr") -> value * 3600
            unit.startsWith("min") -> value * 60
            else -> value
        }
    }
}
