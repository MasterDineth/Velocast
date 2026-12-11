package com.mastersoft.velocast

/**
 * Feature flags gating optional post-v2.1 capabilities (`S18A`, `S18B`).
 */
object FeatureFlags {
    /**
     * Default value for File & Photo Recovery (`true` by default starting in `v2.2.0`;
     * still toggleable in Settings -> Advanced).
     */
    const val FILE_RECOVERY: Boolean = true

    /**
     * Default value for Opus Audio Forwarding (`false` by default in release;
     * toggleable in Settings -> Advanced).
     */
    const val AUDIO_FORWARDING: Boolean = false

    fun isFileRecoveryEnabled(prefs: MirrorPreferences): Boolean = prefs.fileRecoveryEnabled

    fun isAudioForwardingEnabled(prefs: MirrorPreferences): Boolean = prefs.audioForwardingEnabled
}
