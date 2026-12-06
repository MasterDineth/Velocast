package com.mastersoft.velocast.host.ui.navigation

import android.content.Context
import android.content.Intent
import com.mastersoft.velocast.host.HostMainActivity

/**
 * Deep-link Intent contract used by persistent keep-alive and regression notifications to open
 * the right screen inside [HostMainActivity].
 */
object HostNavigationContract {
    const val EXTRA_TARGET_SCREEN = "com.mastersoft.velocast.host.extra.TARGET_SCREEN"
    const val EXTRA_FOCUS_ITEM_ID = "com.mastersoft.velocast.host.extra.FOCUS_ITEM_ID"

    const val TARGET_FIRST_RUN = "first_run"
    const val TARGET_PREPARE = "prepare"
    const val TARGET_PAIRING = "pairing"
    const val TARGET_STATUS = "status"
    const val TARGET_ADVANCED = "advanced"

    fun createLaunchIntent(
        context: Context,
        targetScreen: String,
        focusItemId: String? = null
    ): Intent = Intent(context.applicationContext, HostMainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_TARGET_SCREEN, targetScreen)
        if (!focusItemId.isNullOrBlank()) {
            putExtra(EXTRA_FOCUS_ITEM_ID, focusItemId)
        }
    }

    fun parseTarget(intent: Intent?): HostLaunchTarget? {
        val screen = intent?.getStringExtra(EXTRA_TARGET_SCREEN) ?: return null
        val focusItemId = intent.getStringExtra(EXTRA_FOCUS_ITEM_ID)?.takeIf { it.isNotBlank() }
        return HostLaunchTarget(screen = screen, focusItemId = focusItemId)
    }
}

/** Parsed deep-link target extracted from a notification or launcher Intent. */
data class HostLaunchTarget(val screen: String, val focusItemId: String? = null)
