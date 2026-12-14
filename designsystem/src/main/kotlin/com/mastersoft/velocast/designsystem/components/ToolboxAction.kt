package com.mastersoft.velocast.designsystem.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

/**
 * Remote hardware, media, and navigation actions available in [ToolboxSheet].
 */
enum class ToolboxAction(val storageKey: String) {
    Back("back"),
    Home("home"),
    Recents("recents"),
    VolumeDown("volume_down"),
    VolumeUp("volume_up"),
    AudioMute("audio_mute"),
    Wake("wake"),
    ScreenOff("screen_off"),
    Keyboard("keyboard"),
    Screenshot("screenshot");

    companion object {
        /** Resolves a persisted [storageKey] back to a [ToolboxAction], or `null` if unknown. */
        fun fromStorageKey(key: String): ToolboxAction? =
            entries.firstOrNull { it.storageKey == key }
    }
}

/**
 * Visual and accessibility metadata for a [ToolboxAction].
 */
@Immutable
data class ToolboxActionSpec(
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int,
    @StringRes val shortLabelRes: Int
)

internal val ToolboxPrimaryActions: List<ToolboxAction> = listOf(
    ToolboxAction.Back,
    ToolboxAction.Home,
    ToolboxAction.Recents,
    ToolboxAction.VolumeDown,
    ToolboxAction.VolumeUp,
    ToolboxAction.AudioMute
)

internal val ToolboxUtilityActions: List<ToolboxAction> = listOf(
    ToolboxAction.Wake,
    ToolboxAction.ScreenOff,
    ToolboxAction.Keyboard,
    ToolboxAction.Screenshot
)

/**
 * Returns the icon, accessible full label, and compact tile label for [action].
 */
fun toolboxActionSpec(action: ToolboxAction, isAudioMuted: Boolean = false): ToolboxActionSpec =
    when (action) {
        ToolboxAction.Back -> ToolboxActionSpec(
            iconRes = VeloCastIcons.ArrowBack,
            labelRes = R.string.vc_toolbox_back,
            shortLabelRes = R.string.vc_toolbox_short_back
        )

        ToolboxAction.Home -> ToolboxActionSpec(
            iconRes = VeloCastIcons.Home,
            labelRes = R.string.vc_toolbox_home,
            shortLabelRes = R.string.vc_toolbox_short_home
        )

        ToolboxAction.Recents -> ToolboxActionSpec(
            iconRes = VeloCastIcons.Recents,
            labelRes = R.string.vc_toolbox_recents,
            shortLabelRes = R.string.vc_toolbox_short_recents
        )

        ToolboxAction.VolumeDown -> ToolboxActionSpec(
            iconRes = VeloCastIcons.VolumeDown,
            labelRes = R.string.vc_toolbox_volume_down,
            shortLabelRes = R.string.vc_toolbox_short_volume_down
        )

        ToolboxAction.VolumeUp -> ToolboxActionSpec(
            iconRes = VeloCastIcons.VolumeUp,
            labelRes = R.string.vc_toolbox_volume_up,
            shortLabelRes = R.string.vc_toolbox_short_volume_up
        )

        ToolboxAction.AudioMute -> if (isAudioMuted) {
            ToolboxActionSpec(
                iconRes = VeloCastIcons.VolumeOff,
                labelRes = R.string.vc_toolbox_unmute_audio,
                shortLabelRes = R.string.vc_toolbox_short_unmute
            )
        } else {
            ToolboxActionSpec(
                iconRes = VeloCastIcons.VolumeMute,
                labelRes = R.string.vc_toolbox_mute_audio,
                shortLabelRes = R.string.vc_toolbox_short_mute
            )
        }

        ToolboxAction.Wake -> ToolboxActionSpec(
            iconRes = VeloCastIcons.Wake,
            labelRes = R.string.vc_toolbox_wake,
            shortLabelRes = R.string.vc_toolbox_short_wake
        )

        ToolboxAction.ScreenOff -> ToolboxActionSpec(
            iconRes = VeloCastIcons.ScreenOff,
            labelRes = R.string.vc_toolbox_screen_off,
            shortLabelRes = R.string.vc_toolbox_short_screen_off
        )

        ToolboxAction.Keyboard -> ToolboxActionSpec(
            iconRes = VeloCastIcons.Keyboard,
            labelRes = R.string.vc_toolbox_keyboard,
            shortLabelRes = R.string.vc_toolbox_short_keyboard
        )

        ToolboxAction.Screenshot -> ToolboxActionSpec(
            iconRes = VeloCastIcons.Screenshot,
            labelRes = R.string.vc_toolbox_screenshot,
            shortLabelRes = R.string.vc_toolbox_short_screenshot
        )
    }
