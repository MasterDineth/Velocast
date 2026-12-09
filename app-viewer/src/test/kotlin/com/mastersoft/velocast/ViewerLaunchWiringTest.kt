package com.mastersoft.velocast

import com.mastersoft.velocast.client.ConnectionLaunchSource
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerLaunchWiringTest {

    @Test
    fun parsesAppShortcutAutoConnectAsPreferLastUsed() {
        val cmd = ViewerLaunchRouter.parse(
            action = ViewerLaunchActions.ACTION_AUTO_CONNECT,
            deviceIdExtra = null,
            sourceExtra = ViewerLaunchActions.SOURCE_APP_SHORTCUT
        )
        assertEquals(
            ViewerLaunchCommand.AutoConnect(
                source = ConnectionLaunchSource.APP_SHORTCUT,
                preferLastUsed = true
            ),
            cmd
        )
    }

    @Test
    fun parsesQuickSettingsTileAutoConnectAsPreferLastUsed() {
        val cmd = ViewerLaunchRouter.parse(
            action = ViewerLaunchActions.ACTION_AUTO_CONNECT,
            deviceIdExtra = null,
            sourceExtra = ViewerLaunchActions.SOURCE_QUICK_SETTINGS_TILE
        )
        assertEquals(
            ViewerLaunchCommand.AutoConnect(
                source = ConnectionLaunchSource.QUICK_SETTINGS_TILE,
                preferLastUsed = true
            ),
            cmd
        )
    }

    @Test
    fun parsesConnectDeviceShortcutWithTargetId() {
        val cmd = ViewerLaunchRouter.parse(
            action = ViewerLaunchActions.ACTION_CONNECT_DEVICE,
            deviceIdExtra = "pixel-4a",
            sourceExtra = ViewerLaunchActions.SOURCE_APP_SHORTCUT
        )
        assertEquals(
            ViewerLaunchCommand.ConnectDevice(
                deviceId = "pixel-4a",
                source = ConnectionLaunchSource.APP_SHORTCUT
            ),
            cmd
        )
    }

    @Test
    fun parsesNotificationDisconnectAndRetryActions() {
        assertEquals(
            ViewerLaunchCommand.Disconnect,
            ViewerLaunchRouter.parse(
                action = ViewerLaunchActions.ACTION_DISCONNECT,
                deviceIdExtra = null,
                sourceExtra = ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        )
        assertEquals(
            ViewerLaunchCommand.RetryNow,
            ViewerLaunchRouter.parse(
                action = ViewerLaunchActions.ACTION_RETRY_NOW,
                deviceIdExtra = null,
                sourceExtra = ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        )
    }

    @Test
    fun parsesMainLaunchAccordingToAutoConnectPreference() {
        assertEquals(
            ViewerLaunchCommand.OpenHome,
            ViewerLaunchRouter.parse(
                action = "android.intent.action.MAIN",
                deviceIdExtra = null,
                sourceExtra = null,
                autoConnectOnMain = false
            )
        )
        assertEquals(
            ViewerLaunchCommand.AutoConnect(
                source = ConnectionLaunchSource.APP_LAUNCH,
                preferLastUsed = false
            ),
            ViewerLaunchRouter.parse(
                action = "android.intent.action.MAIN",
                deviceIdExtra = null,
                sourceExtra = null,
                autoConnectOnMain = true
            )
        )
        assertEquals(
            ViewerLaunchCommand.OpenFileRecovery,
            ViewerLaunchRouter.parse(
                action = ViewerLaunchActions.ACTION_OPEN_FILE_RECOVERY,
                deviceIdExtra = null,
                sourceExtra = ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        )
    }
}
