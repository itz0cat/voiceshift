package com.voiceshift.mod.config

import android.net.Uri

enum class VoicePreset(val id: Int, val label: String, val defaultPitch: Float, val defaultFormant: Float) {
    OFF(0, "Off", 0f, 0f),
    DEEP(1, "Deep", -4.5f, -3f),
    HIGH(2, "High", 4.5f, 2.5f),
    CHIPMUNK(3, "Chipmunk", 9.5f, 5f),
    ROBOT(4, "Robot", -1.5f, 0f),
    RADIO(5, "Radio", 0f, 0f),
    WHISPER(6, "Whisper", 1f, 1.5f);

    companion object {
        fun fromId(id: Int): VoicePreset = entries.firstOrNull { it.id == id } ?: OFF
    }
}

data class VoiceShiftConfig(
    val enabled: Boolean = false,
    val presetId: Int = VoicePreset.OFF.id,
    val pitchSemitones: Float = 0f,
    val formantShift: Float = 0f,
    val updatedAtMs: Long = 0L
)

object ConfigContract {
    const val AUTHORITY = "com.voiceshift.mod.config"
    const val PREFS_NAME = "voiceshift_settings"

    const val KEY_ENABLED = "enabled"
    const val KEY_PRESET = "preset"
    const val KEY_PITCH = "pitch"
    const val KEY_FORMANT = "formant"
    const val KEY_UPDATED_AT = "updated_at"
    const val KEY_HEARTBEAT_TS = "heartbeat_ts"
    const val KEY_HOOK_DETAIL = "hook_detail"

    val SETTINGS_URI: Uri = Uri.parse("content://$AUTHORITY/settings")
    val HEARTBEAT_URI: Uri = Uri.parse("content://$AUTHORITY/heartbeat")

    const val METHOD_HEARTBEAT = "heartbeat"
    const val ARG_HOOK_DETAIL = "detail"

    const val HEARTBEAT_TIMEOUT_MS = 10_000L
}
