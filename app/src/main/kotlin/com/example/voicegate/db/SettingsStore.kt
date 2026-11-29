package com.example.voicegate.db

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoiceGateSettings(
    val wakePhrases: String = "Arise, Alpha, Arise Alpha",
    val requireWakePhrase: Boolean = false,
    val ownerThreshold: Float = 0.62f,
    val kwsThreshold: Float = 0.25f,
    val kwsScore: Float = 1.5f,
    val ttsFeedback: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val guardEnabled: Boolean = false
) {
    fun wakePhraseList(): List<String> =
        wakePhrases.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("voicegate_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings = _settings.asStateFlow()

    private fun load(): VoiceGateSettings = VoiceGateSettings(
        wakePhrases = prefs.getString("wake_phrases", "Arise, Alpha, Arise Alpha") ?: "Arise, Alpha, Arise Alpha",
        requireWakePhrase = prefs.getBoolean("require_wake_phrase", false),
        ownerThreshold = prefs.getFloat("owner_threshold", 0.62f),
        kwsThreshold = prefs.getFloat("kws_threshold", 0.25f),
        kwsScore = prefs.getFloat("kws_score", 1.5f),
        ttsFeedback = prefs.getBoolean("tts_feedback", true),
        autoStartOnBoot = prefs.getBoolean("auto_start_boot", false),
        guardEnabled = prefs.getBoolean("guard_enabled", false)
    )

    fun update(transform: (VoiceGateSettings) -> VoiceGateSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString("wake_phrases", next.wakePhrases)
            .putBoolean("require_wake_phrase", next.requireWakePhrase)
            .putFloat("owner_threshold", next.ownerThreshold)
            .putFloat("kws_threshold", next.kwsThreshold)
            .putFloat("kws_score", next.kwsScore)
            .putBoolean("tts_feedback", next.ttsFeedback)
            .putBoolean("auto_start_boot", next.autoStartOnBoot)
            .putBoolean("guard_enabled", next.guardEnabled)
            .apply()
        _settings.value = next
    }
}
