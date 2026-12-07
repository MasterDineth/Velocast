package com.mastersoft.velocast

/**
 * Feature flags gating optional post-v2.1 capabilities (`S18A`).
 */
object FeatureFlags {
    /** Default value for File & Photo Recovery (`false` in release builds). */
    const val FILE_RECOVERY: Boolean = false

    fun isFileRecoveryEnabled(prefs: MirrorPreferences): Boolean = prefs.fileRecoveryEnabled
}
