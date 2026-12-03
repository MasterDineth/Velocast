package com.mastersoft.velocast

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.SessionState

/** Quick Settings tile launching VeloCast auto-connect / active session view (`S11B`). */
class VeloCastQuickSettingsTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val app = applicationContext as? VeloCastViewerApplication
        val state = app?.coordinator?.state?.value ?: CoordinatorState.Idle
        tile.label = getString(R.string.qs_tile_label)
        when (state) {
            is CoordinatorState.Active -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (state.sessionState is SessionState.Reconnecting) {
                        getString(R.string.qs_tile_subtitle_reconnecting, state.device.displayName)
                    } else {
                        getString(R.string.qs_tile_subtitle_active, state.device.displayName)
                    }
                }
            }

            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.qs_tile_subtitle_idle)
                }
            }
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ConnectActivity::class.java).apply {
            action = ViewerLaunchActions.ACTION_AUTO_CONNECT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(
                ViewerLaunchActions.EXTRA_LAUNCH_SOURCE,
                ViewerLaunchActions.SOURCE_QUICK_SETTINGS_TILE
            )
        }
        val wrapper = PendingIntentActivityWrapper(
            this,
            REQ_QS_TILE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT,
            false
        )
        TileServiceCompat.startActivityAndCollapse(this, wrapper)
    }

    private companion object {
        const val REQ_QS_TILE = 200
    }
}
