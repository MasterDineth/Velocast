package com.mastersoft.velocast

/**
 * Feature flags gating optional post-v2.1 capabilities (`S18A`).
 */
object FeatureFlags {
    /**
     * Default value for File & Photo Recovery (`true` by default starting in `v2.2.0`;
     * still toggleable in Settings -> Advanced).
     */
    const val FILE_RECOVERY: Boolean = true

    fun isFileRecoveryEnabled(prefs: MirrorPreferences): Boolean = prefs.fileRecoveryEnabled
}
