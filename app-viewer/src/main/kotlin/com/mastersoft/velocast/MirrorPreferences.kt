package com.mastersoft.velocast

import android.content.Context
import android.content.SharedPreferences
import com.mastersoft.velocast.client.ClientCodecPreference
import com.mastersoft.velocast.client.StreamConfig
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput

private const val BITRATE_AUTO = 8_000_000
private const val BITRATE_BALANCED = 6_000_000
private const val BITRATE_MAX = 12_000_000
private const val BPS_PER_MBPS = 1_000_000
private const val MIN_CUSTOM_BITRATE_MBPS = 1
private const val MAX_CUSTOM_BITRATE_MBPS = 40
private const val UNSET_CUSTOM_BITRATE_MBPS = -1
private const val FPS_60 = 60
private const val SCALE_FULL = 1.0f
private const val SCALE_BALANCED = 0.75f
private const val SCALE_HALF = 0.5f

/** Bitrate display unit for the performance HUD (`S13B`). */
enum class HudBitrateUnit(val key: String) {
    MBPS("mbps"),
    MB_PER_SEC("mb_per_sec");

    companion object {
        fun fromKey(key: String?): HudBitrateUnit = entries.firstOrNull { it.key == key } ?: MBPS
    }
}

/** Video encoder/codec preference for live mirroring and zero-reencode MP4 recording (`S18C`). */
enum class StreamCodecPreference(val key: String) {
    AUTO("auto"),
    H264("h264"),
    HEVC("hevc");

    fun toClientCodecPreference(): ClientCodecPreference = when (this) {
        AUTO -> ClientCodecPreference.AUTO
        H264 -> ClientCodecPreference.H264_ONLY
        HEVC -> ClientCodecPreference.PREFER_H265
    }

    companion object {
        fun fromKey(key: String?): StreamCodecPreference =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** Stream quality presets exposed in Settings (`S13B`). */
enum class StreamQualityPreset(
    val key: String,
    val bitrateBps: Int,
    val fps: Int,
    val scale: Float
) {
    AUTO("auto", BITRATE_AUTO, FPS_60, SCALE_FULL),
    BALANCED("balanced", BITRATE_BALANCED, FPS_60, SCALE_BALANCED),
    MAX("max", BITRATE_MAX, FPS_60, SCALE_FULL);

    fun toStreamConfig(): StreamConfig = StreamConfig(
        bitrateBps = bitrateBps,
        fps = fps,
        scale = scale
    )

    companion object {
        fun fromKey(key: String?): StreamQualityPreset =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** App-private preference store for `:app-viewer` UI, recording, and stream settings. */
class MirrorPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("velocast_prefs", Context.MODE_PRIVATE)

    var hudEnabled: Boolean
        get() = prefs.getBoolean("hud_enabled_v2", false)
        set(v) = prefs.edit().putBoolean("hud_enabled_v2", v).apply()

    var hudCorner: HudCorner
        get() {
            val raw = prefs.getString("hud_corner_v2", HudCorner.TopEnd.name)
            return HudCorner.entries.firstOrNull { it.name == raw } ?: HudCorner.TopEnd
        }
        set(v) = prefs.edit().putString("hud_corner_v2", v.name).apply()

    var hudOpacity: Float
        get() = prefs.getFloat("hud_opacity_v2", DEFAULT_HUD_OPACITY)
            .coerceIn(MIN_HUD_OPACITY, MAX_HUD_OPACITY)
        set(v) = prefs.edit()
            .putFloat("hud_opacity_v2", v.coerceIn(MIN_HUD_OPACITY, MAX_HUD_OPACITY))
            .apply()

    var hudShowFps: Boolean
        get() = prefs.getBoolean("hud_show_fps", true)
        set(v) = prefs.edit().putBoolean("hud_show_fps", v).apply()

    var hudShowLatency: Boolean
        get() = prefs.getBoolean("hud_show_latency", true)
        set(v) = prefs.edit().putBoolean("hud_show_latency", v).apply()

    var hudShowBitrate: Boolean
        get() = prefs.getBoolean("hud_show_bitrate", true)
        set(v) = prefs.edit().putBoolean("hud_show_bitrate", v).apply()

    var hudBitrateUnit: HudBitrateUnit
        get() = HudBitrateUnit.fromKey(
            prefs.getString("hud_bitrate_unit", HudBitrateUnit.MBPS.key)
        )
        set(v) = prefs.edit().putString("hud_bitrate_unit", v.key).apply()

    var keepScreenAwake: Boolean
        get() = prefs.getBoolean("pref_keep_awake", true)
        set(v) = prefs.edit().putBoolean("pref_keep_awake", v).apply()

    var autoConnectEnabled: Boolean
        get() = prefs.getBoolean("pref_auto_connect", true)
        set(v) = prefs.edit().putBoolean("pref_auto_connect", v).apply()

    var clipboardHostToViewerEnabled: Boolean
        get() = prefs.getBoolean("pref_clipboard_host_to_viewer", false)
        set(v) = prefs.edit().putBoolean("pref_clipboard_host_to_viewer", v).apply()

    var lastUsedDeviceId: String?
        get() = prefs.getString("pref_last_used_device_id", null)
        set(v) = prefs.edit().putString("pref_last_used_device_id", v).apply()

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean("pref_onboarding_completed", false)
        set(v) = prefs.edit().putBoolean("pref_onboarding_completed", v).apply()

    var qualityPreset: StreamQualityPreset
        get() = StreamQualityPreset.fromKey(
            prefs.getString("pref_quality_preset", StreamQualityPreset.AUTO.key)
        )
        set(v) = prefs.edit().putString("pref_quality_preset", v.key).apply()

    var streamCodecPreference: StreamCodecPreference
        get() = StreamCodecPreference.fromKey(
            prefs.getString(KEY_STREAM_CODEC, StreamCodecPreference.AUTO.key)
        )
        set(v) = prefs.edit().putString(KEY_STREAM_CODEC, v.key).apply()

    var customBitrateMbps: Int?
        get() {
            val raw = prefs.getInt(KEY_CUSTOM_BITRATE_MBPS, UNSET_CUSTOM_BITRATE_MBPS)
            return if (raw >= MIN_CUSTOM_BITRATE_MBPS) {
                raw.coerceIn(MIN_CUSTOM_BITRATE_MBPS, MAX_CUSTOM_BITRATE_MBPS)
            } else {
                null
            }
        }
        set(v) {
            if (v == null || v < MIN_CUSTOM_BITRATE_MBPS) {
                prefs.edit().remove(KEY_CUSTOM_BITRATE_MBPS).apply()
            } else {
                val safe = v.coerceIn(MIN_CUSTOM_BITRATE_MBPS, MAX_CUSTOM_BITRATE_MBPS)
                prefs.edit().putInt(KEY_CUSTOM_BITRATE_MBPS, safe).apply()
            }
        }

    var streamResolutionScale: Float
        get() {
            if (!prefs.contains(KEY_STREAM_RESOLUTION_SCALE)) {
                return qualityPreset.scale
            }
            val raw = prefs.getFloat(KEY_STREAM_RESOLUTION_SCALE, qualityPreset.scale)
            return sanitizeScale(raw)
        }
        set(v) = prefs.edit()
            .putFloat(KEY_STREAM_RESOLUTION_SCALE, sanitizeScale(v))
            .apply()

    /** Resolves the effective [StreamConfig] combining [qualityPreset] with bitrate/scale overrides. */
    fun resolveStreamConfig(): StreamConfig {
        val preset = qualityPreset
        val bitrateBps = customBitrateMbps?.let { it * BPS_PER_MBPS } ?: preset.bitrateBps
        return StreamConfig(
            bitrateBps = bitrateBps,
            fps = preset.fps,
            scale = streamResolutionScale
        )
    }

    /** Clears custom bitrate and resolution scale overrides so [qualityPreset] applies directly. */
    fun clearStreamOverrides() {
        prefs.edit()
            .remove(KEY_CUSTOM_BITRATE_MBPS)
            .remove(KEY_STREAM_RESOLUTION_SCALE)
            .apply()
    }

    var recordingIncludeAudio: Boolean
        get() = prefs.getBoolean(KEY_RECORDING_INCLUDE_AUDIO, true)
        set(v) = prefs.edit().putBoolean(KEY_RECORDING_INCLUDE_AUDIO, v).apply()

    var recordingSubfolder: String
        get() = MediaStoreRecordingOutput.sanitizeSubfolder(
            prefs.getString(KEY_RECORDING_SUBFOLDER, MediaStoreRecordingOutput.DEFAULT_SUBFOLDER)
        )
        set(v) = prefs.edit()
            .putString(KEY_RECORDING_SUBFOLDER, MediaStoreRecordingOutput.sanitizeSubfolder(v))
            .apply()

    var toolboxOffsetX: Int
        get() = prefs.getInt("pref_toolbox_offset_x", 0)
        set(v) = prefs.edit().putInt("pref_toolbox_offset_x", v).apply()

    var toolboxOffsetY: Int
        get() = prefs.getInt("pref_toolbox_offset_y", 0)
        set(v) = prefs.edit().putInt("pref_toolbox_offset_y", v).apply()

    var enabledToolboxActions: Set<ToolboxAction>
        get() {
            val stored = prefs.getStringSet(KEY_ENABLED_TOOLBOX_ACTIONS, null)
                ?: return ToolboxAction.entries.toSet()
            return stored.mapNotNull { ToolboxAction.fromStorageKey(it) }.toSet()
        }
        set(v) = prefs.edit()
            .putStringSet(KEY_ENABLED_TOOLBOX_ACTIONS, v.map { it.storageKey }.toSet())
            .apply()

    fun resetToolboxActions() {
        prefs.edit().remove(KEY_ENABLED_TOOLBOX_ACTIONS).apply()
    }

    var redactDiagnosticsIp: Boolean
        get() = prefs.getBoolean("pref_redact_diag_ip", true)
        set(v) = prefs.edit().putBoolean("pref_redact_diag_ip", v).apply()

    var fileRecoveryEnabled: Boolean
        get() = prefs.getBoolean("pref_file_recovery_enabled", FeatureFlags.FILE_RECOVERY)
        set(v) = prefs.edit().putBoolean("pref_file_recovery_enabled", v).apply()

    var audioForwardingEnabled: Boolean
        get() = prefs.getBoolean("pref_audio_forwarding_enabled", FeatureFlags.AUDIO_FORWARDING)
        set(v) = prefs.edit().putBoolean("pref_audio_forwarding_enabled", v).apply()

    var recoveryDestinationTreeUri: String?
        get() = prefs.getString("pref_recovery_dest_tree_uri", null)
        set(v) = prefs.edit().putString("pref_recovery_dest_tree_uri", v).apply()

    var recoveryDestinationLabel: String?
        get() = prefs.getString("pref_recovery_dest_label", null)
        set(v) = prefs.edit().putString("pref_recovery_dest_label", v).apply()

    var recoveryExplorerViewMode: String?
        get() = prefs.getString("pref_recovery_explorer_view_mode", null)
        set(v) = prefs.edit().putString("pref_recovery_explorer_view_mode", v).apply()

    fun readRecoverySortPreference(): Pair<String, Boolean>? {
        val field = prefs.getString("pref_recovery_sort_field", null) ?: return null
        val ascending = prefs.getBoolean("pref_recovery_sort_ascending", false)
        return field to ascending
    }

    fun saveRecoverySortPreference(fieldName: String, ascending: Boolean) {
        prefs.edit()
            .putString("pref_recovery_sort_field", fieldName)
            .putBoolean("pref_recovery_sort_ascending", ascending)
            .apply()
    }

    private fun sanitizeScale(value: Float): Float = if (value.isFinite()) {
        value.coerceIn(ProtocolV2.MIN_SCALE, ProtocolV2.MAX_SCALE)
    } else {
        SCALE_FULL
    }

    companion object {
        val CUSTOM_BITRATE_OPTIONS_MBPS: List<Int> = listOf(4, 6, 8, 12, 16)
        val RESOLUTION_SCALE_OPTIONS: List<Float> = listOf(SCALE_FULL, SCALE_BALANCED, SCALE_HALF)
        private const val MIN_HUD_OPACITY = 0.2f
        private const val MAX_HUD_OPACITY = 1.0f
        private const val DEFAULT_HUD_OPACITY = 0.85f
        private const val KEY_ENABLED_TOOLBOX_ACTIONS = "pref_toolbox_enabled_actions_v1"
        private const val KEY_STREAM_CODEC = "pref_stream_codec"
        private const val KEY_CUSTOM_BITRATE_MBPS = "pref_custom_bitrate_mbps"
        private const val KEY_STREAM_RESOLUTION_SCALE = "pref_stream_resolution_scale"
        private const val KEY_RECORDING_INCLUDE_AUDIO = "pref_recording_include_audio"
        private const val KEY_RECORDING_SUBFOLDER = "pref_recording_subfolder"
    }
}
