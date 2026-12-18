package com.mastersoft.velocast.host

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * UI-level Host preferences persisted across app restarts (`S14`).
 * Never stores secrets or PINs.
 */
class HostPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    var firstRunCompleted: Boolean
        get() = prefs.getBoolean(KEY_FIRST_RUN_COMPLETED, false)
        set(value) {
            prefs.edit { putBoolean(KEY_FIRST_RUN_COMPLETED, value) }
        }

    var pairedAtEpochMs: Long?
        get() = prefs.getLong(KEY_PAIRED_AT_MS, MISSING_LONG).takeIf { it != MISSING_LONG }
        set(value) {
            prefs.edit {
                if (value == null) {
                    remove(KEY_PAIRED_AT_MS)
                } else {
                    putLong(KEY_PAIRED_AT_MS, value)
                }
            }
        }

    var pairedViewerName: String?
        get() = prefs.getString(KEY_PAIRED_VIEWER_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) {
            val sanitized = value?.trim()?.takeIf { it.isNotEmpty() }
            prefs.edit {
                if (sanitized == null) {
                    remove(KEY_PAIRED_VIEWER_NAME)
                } else {
                    putString(KEY_PAIRED_VIEWER_NAME, sanitized)
                }
            }
        }

    var accessRevoked: Boolean
        get() = prefs.getBoolean(KEY_ACCESS_REVOKED, false)
        set(value) {
            prefs.edit { putBoolean(KEY_ACCESS_REVOKED, value) }
        }

    fun clearAll() {
        prefs.edit { clear() }
    }

    companion object {
        const val PREFS_NAME = "velocast_host_ui_prefs"
        private const val KEY_FIRST_RUN_COMPLETED = "first_run_completed"
        private const val KEY_PAIRED_AT_MS = "paired_at_epoch_ms"
        private const val KEY_PAIRED_VIEWER_NAME = "paired_viewer_name"
        private const val KEY_ACCESS_REVOKED = "access_revoked"
        private const val MISSING_LONG = -1L
    }
}
