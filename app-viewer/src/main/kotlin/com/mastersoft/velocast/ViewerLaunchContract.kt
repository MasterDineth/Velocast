package com.mastersoft.velocast

import com.mastersoft.velocast.client.ConnectionLaunchSource

/** Intent actions and extras shared by shortcuts, Quick Settings tile, and notifications. */
object ViewerLaunchActions {
    const val ACTION_AUTO_CONNECT = "com.mastersoft.velocast.action.AUTO_CONNECT"
    const val ACTION_CONNECT_DEVICE = "com.mastersoft.velocast.action.CONNECT_DEVICE"
    const val ACTION_RETRY_NOW = "com.mastersoft.velocast.action.RETRY_NOW"
    const val ACTION_DISCONNECT = "com.mastersoft.velocast.action.DISCONNECT"
    const val ACTION_OPEN_FILE_RECOVERY = "com.mastersoft.velocast.action.OPEN_FILE_RECOVERY"

    const val EXTRA_DEVICE_ID = "extra_device_id"
    const val EXTRA_LAUNCH_SOURCE = "extra_launch_source"

    const val SOURCE_APP_LAUNCH = "app_launch"
    const val SOURCE_APP_SHORTCUT = "app_shortcut"
    const val SOURCE_QUICK_SETTINGS_TILE = "quick_settings_tile"
    const val SOURCE_NOTIFICATION_ACTION = "notification_action"
}

/** Parsed viewer launch command routed to [com.mastersoft.velocast.client.ConnectionCoordinator]. */
sealed interface ViewerLaunchCommand {
    data class AutoConnect(val source: ConnectionLaunchSource, val preferLastUsed: Boolean) :
        ViewerLaunchCommand

    data class ConnectDevice(val deviceId: String, val source: ConnectionLaunchSource) :
        ViewerLaunchCommand

    data object RetryNow : ViewerLaunchCommand

    data object Disconnect : ViewerLaunchCommand

    data object OpenFileRecovery : ViewerLaunchCommand

    data object OpenHome : ViewerLaunchCommand
}

/** Pure-Kotlin parser for launcher, shortcut, QS tile, and notification Intents. */
object ViewerLaunchRouter {
    fun parse(
        action: String?,
        deviceIdExtra: String?,
        sourceExtra: String?,
        autoConnectOnMain: Boolean = false
    ): ViewerLaunchCommand = when (action) {
        ViewerLaunchActions.ACTION_AUTO_CONNECT -> {
            val source = parseSource(sourceExtra, ConnectionLaunchSource.APP_LAUNCH)
            val preferLast = source == ConnectionLaunchSource.APP_SHORTCUT ||
                source == ConnectionLaunchSource.QUICK_SETTINGS_TILE
            ViewerLaunchCommand.AutoConnect(source = source, preferLastUsed = preferLast)
        }

        ViewerLaunchActions.ACTION_CONNECT_DEVICE -> {
            val trimmedId = deviceIdExtra?.trim().orEmpty()
            if (trimmedId.isEmpty()) {
                ViewerLaunchCommand.OpenHome
            } else {
                val source = parseSource(sourceExtra, ConnectionLaunchSource.USER_SELECTION)
                ViewerLaunchCommand.ConnectDevice(deviceId = trimmedId, source = source)
            }
        }

        ViewerLaunchActions.ACTION_RETRY_NOW -> ViewerLaunchCommand.RetryNow

        ViewerLaunchActions.ACTION_DISCONNECT -> ViewerLaunchCommand.Disconnect

        ViewerLaunchActions.ACTION_OPEN_FILE_RECOVERY -> ViewerLaunchCommand.OpenFileRecovery

        else -> if (autoConnectOnMain) {
            ViewerLaunchCommand.AutoConnect(
                source = ConnectionLaunchSource.APP_LAUNCH,
                preferLastUsed = false
            )
        } else {
            ViewerLaunchCommand.OpenHome
        }
    }

    fun parseSource(raw: String?, default: ConnectionLaunchSource): ConnectionLaunchSource =
        when (raw) {
            ViewerLaunchActions.SOURCE_APP_SHORTCUT -> ConnectionLaunchSource.APP_SHORTCUT

            ViewerLaunchActions.SOURCE_QUICK_SETTINGS_TILE ->
                ConnectionLaunchSource.QUICK_SETTINGS_TILE

            ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION ->
                ConnectionLaunchSource.NOTIFICATION_ACTION

            ViewerLaunchActions.SOURCE_APP_LAUNCH -> ConnectionLaunchSource.APP_LAUNCH

            else -> default
        }
}
