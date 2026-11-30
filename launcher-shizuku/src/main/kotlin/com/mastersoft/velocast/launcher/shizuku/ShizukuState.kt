package com.mastersoft.velocast.launcher.shizuku

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Availability and authorization states for the optional Shizuku launcher (`S09`). */
sealed interface ShizukuState {
    /** Neither Shizuku app nor Sui service is available on the device. */
    data object NotInstalled : ShizukuState

    /** Shizuku app is installed, but its privileged service binder is not active yet. */
    data object NotRunning : ShizukuState

    /** Shizuku binder is reachable, but the user has not granted VeloCast Host permission yet. */
    data object PermissionNeeded : ShizukuState

    /** Shizuku binder is live and VeloCast Host is authorized to bind [ServerUserService]. */
    data object Ready : ShizukuState
}

/** Exact single next action required from the user for a given [ShizukuState]. */
enum class ShizukuNextAction {
    INSTALL_SHIZUKU,
    START_SHIZUKU,
    REQUEST_PERMISSION,
    NONE
}

/** Maps each [ShizukuState] to the exact next user action. */
fun ShizukuState.nextAction(): ShizukuNextAction = when (this) {
    ShizukuState.NotInstalled -> ShizukuNextAction.INSTALL_SHIZUKU
    ShizukuState.NotRunning -> ShizukuNextAction.START_SHIZUKU
    ShizukuState.PermissionNeeded -> ShizukuNextAction.REQUEST_PERMISSION
    ShizukuState.Ready -> ShizukuNextAction.NONE
}

/** Guidance constants and safe Intent helpers for installing or starting Shizuku (`L5`). */
object ShizukuGuidance {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SETUP_GUIDE_URL =
        "https://shizuku.rikka.app/guide/setup.html#start-via-wireless-debugging"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    const val RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases"

    fun createLaunchShizukuIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createViewUrlIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
