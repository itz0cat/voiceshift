package com.voiceshift.mod.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle

/**
 * Cross-process configuration and heartbeat provider.
 *
 * In LSPatch embedded mode the module APK runs inside Discord's process/UID while
 * the module UI runs in com.voiceshift.mod's UID, so MODE_WORLD_READABLE
 * SharedPreferences cannot be relied upon. A ContentProvider exposes settings
 * cleanly over Binder IPC without root.
 */
class ConfigProvider : ContentProvider() {

    private lateinit var prefs: SharedPreferences

    private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(ConfigContract.AUTHORITY, "settings", MATCH_SETTINGS)
        addURI(ConfigContract.AUTHORITY, "heartbeat", MATCH_HEARTBEAT)
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        prefs = ctx.getSharedPreferences(ConfigContract.PREFS_NAME, Context.MODE_PRIVATE)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        return when (uriMatcher.match(uri)) {
            MATCH_SETTINGS -> {
                MatrixCursor(
                    arrayOf(
                        ConfigContract.KEY_ENABLED,
                        ConfigContract.KEY_PRESET,
                        ConfigContract.KEY_PITCH,
                        ConfigContract.KEY_FORMANT,
                        ConfigContract.KEY_UPDATED_AT
                    )
                ).apply {
                    addRow(
                        arrayOf<Any>(
                            if (prefs.getBoolean(ConfigContract.KEY_ENABLED, false)) 1 else 0,
                            prefs.getInt(ConfigContract.KEY_PRESET, VoicePreset.OFF.id),
                            prefs.getFloat(ConfigContract.KEY_PITCH, 0f),
                            prefs.getFloat(ConfigContract.KEY_FORMANT, 0f),
                            prefs.getLong(ConfigContract.KEY_UPDATED_AT, 0L)
                        )
                    )
                }
            }
            MATCH_HEARTBEAT -> {
                MatrixCursor(
                    arrayOf(
                        ConfigContract.KEY_HEARTBEAT_TS,
                        ConfigContract.KEY_HOOK_DETAIL
                    )
                ).apply {
                    addRow(
                        arrayOf<Any>(
                            prefs.getLong(ConfigContract.KEY_HEARTBEAT_TS, 0L),
                            prefs.getString(ConfigContract.KEY_HOOK_DETAIL, "") ?: ""
                        )
                    )
                }
            }
            else -> null
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == ConfigContract.METHOD_HEARTBEAT) {
            val detail = extras?.getString(ConfigContract.ARG_HOOK_DETAIL) ?: arg ?: ""
            val now = System.currentTimeMillis()
            prefs.edit()
                .putLong(ConfigContract.KEY_HEARTBEAT_TS, now)
                .putString(ConfigContract.KEY_HOOK_DETAIL, detail)
                .apply()
            context?.contentResolver?.notifyChange(ConfigContract.HEARTBEAT_URI, null)
            return Bundle().apply { putLong(ConfigContract.KEY_HEARTBEAT_TS, now) }
        }
        return super.call(method, arg, extras)
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        if (values == null) return 0
        return when (uriMatcher.match(uri)) {
            MATCH_HEARTBEAT -> {
                val now = System.currentTimeMillis()
                val detail = values.getAsString(ConfigContract.KEY_HOOK_DETAIL) ?: ""
                prefs.edit()
                    .putLong(ConfigContract.KEY_HEARTBEAT_TS, now)
                    .putString(ConfigContract.KEY_HOOK_DETAIL, detail)
                    .apply()
                context?.contentResolver?.notifyChange(ConfigContract.HEARTBEAT_URI, null)
                1
            }
            else -> 0
        }
    }

    override fun getType(uri: Uri): String? = when (uriMatcher.match(uri)) {
        MATCH_SETTINGS -> "vnd.android.cursor.item/vnd.${ConfigContract.AUTHORITY}.settings"
        MATCH_HEARTBEAT -> "vnd.android.cursor.item/vnd.${ConfigContract.AUTHORITY}.heartbeat"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val MATCH_SETTINGS = 1
        private const val MATCH_HEARTBEAT = 2

        fun writeSettings(ctx: Context, config: VoiceShiftConfig) {
            val prefs = ctx.getSharedPreferences(ConfigContract.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(ConfigContract.KEY_ENABLED, config.enabled)
                .putInt(ConfigContract.KEY_PRESET, config.presetId)
                .putFloat(ConfigContract.KEY_PITCH, config.pitchSemitones)
                .putFloat(ConfigContract.KEY_FORMANT, config.formantShift)
                .putLong(ConfigContract.KEY_UPDATED_AT, System.currentTimeMillis())
                .apply()
            ctx.contentResolver.notifyChange(ConfigContract.SETTINGS_URI, null)
        }

        fun readSettingsLocal(ctx: Context): VoiceShiftConfig {
            val prefs = ctx.getSharedPreferences(ConfigContract.PREFS_NAME, Context.MODE_PRIVATE)
            return VoiceShiftConfig(
                enabled = prefs.getBoolean(ConfigContract.KEY_ENABLED, false),
                presetId = prefs.getInt(ConfigContract.KEY_PRESET, VoicePreset.OFF.id),
                pitchSemitones = prefs.getFloat(ConfigContract.KEY_PITCH, 0f),
                formantShift = prefs.getFloat(ConfigContract.KEY_FORMANT, 0f),
                updatedAtMs = prefs.getLong(ConfigContract.KEY_UPDATED_AT, 0L)
            )
        }

        fun readHeartbeatLocal(ctx: Context): Pair<Long, String> {
            val prefs = ctx.getSharedPreferences(ConfigContract.PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getLong(ConfigContract.KEY_HEARTBEAT_TS, 0L) to
                (prefs.getString(ConfigContract.KEY_HOOK_DETAIL, "") ?: "")
        }
    }
}
