package com.mastersoft.velocast.designsystem.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import kotlin.math.roundToInt

private val ToolboxRailWidth = 52.dp
private val ToolboxRailCorner = 26.dp
private val ToolboxRailHorizontalPadding = 2.dp
private val ToolboxItemCorner = 24.dp
private val ToolboxIconSize = 20.dp
private val ToolboxElevation = 4.dp
private const val DISABLED_ALPHA = 0.38f
private const val DIVIDER_ALPHA = 0.16f
private const val DISCONNECT_TINT_WEIGHT = 0.75f
private const val MUTED_CONTAINER_ALPHA = 0.28f

/**
 * Remote hardware/navigation actions available in [ToolboxSheet].
 */
enum class ToolboxAction {
    Back,
    Home,
    Recents,
    Wake,
    ScreenOff,
    Keyboard,
    Screenshot,
    AudioMute
}

@Immutable
private data class ToolboxActionSpec(@DrawableRes val iconRes: Int, @StringRes val labelRes: Int)

private fun toolboxSpecFor(action: ToolboxAction, isAudioMuted: Boolean): ToolboxActionSpec =
    when (action) {
        ToolboxAction.Back -> ToolboxActionSpec(VeloCastIcons.ArrowBack, R.string.vc_toolbox_back)

        ToolboxAction.Home -> ToolboxActionSpec(VeloCastIcons.Home, R.string.vc_toolbox_home)

        ToolboxAction.Recents ->
            ToolboxActionSpec(VeloCastIcons.Recents, R.string.vc_toolbox_recents)

        ToolboxAction.Wake -> ToolboxActionSpec(VeloCastIcons.Wake, R.string.vc_toolbox_wake)

        ToolboxAction.ScreenOff ->
            ToolboxActionSpec(VeloCastIcons.ScreenOff, R.string.vc_toolbox_screen_off)

        ToolboxAction.Keyboard ->
            ToolboxActionSpec(VeloCastIcons.Keyboard, R.string.vc_toolbox_keyboard)

        ToolboxAction.Screenshot ->
            ToolboxActionSpec(VeloCastIcons.Screenshot, R.string.vc_toolbox_screenshot)

        ToolboxAction.AudioMute -> if (isAudioMuted) {
            ToolboxActionSpec(VeloCastIcons.VolumeOff, R.string.vc_toolbox_unmute_audio)
        } else {
            ToolboxActionSpec(VeloCastIcons.VolumeUp, R.string.vc_toolbox_mute_audio)
        }
    }

/**
 * Slim vertical dark translucent toolbox rail with keyboard-focusable controls for Back, Home,
 * Recents, Wake, Screen off, Keyboard, Screenshot, and an optional Disconnect action.
 * Remembers its position via [savedOffset] and [onOffsetChange].
 */
@Composable
fun ToolboxSheet(
    onAction: (ToolboxAction) -> Unit,
    modifier: Modifier = Modifier,
    savedOffset: IntOffset = IntOffset.Zero,
    onOffsetChange: ((IntOffset) -> Unit)? = null,
    dragBounds: IntSize? = null,
    enabledActions: Set<ToolboxAction> = ToolboxAction.entries.toSet(),
    isAudioMuted: Boolean = false,
    onDisconnect: (() -> Unit)? = null
) {
    var currentOffset by remember(savedOffset) { mutableStateOf(savedOffset) }
    var sheetSize by remember { mutableStateOf(IntSize.Zero) }
    val sheetLabel = stringResource(R.string.vc_toolbox_sheet_label)

    val dragModifier = toolboxDragModifier(
        onOffsetChange = onOffsetChange,
        dragBounds = dragBounds,
        sheetSize = sheetSize,
        currentOffset = { currentOffset },
        onOffsetUpdated = { currentOffset = it }
    )

    Surface(
        modifier = modifier
            .width(ToolboxRailWidth)
            .onSizeChanged { sheetSize = it }
            .offset { currentOffset }
            .then(dragModifier)
            .semantics { contentDescription = sheetLabel },
        shape = RoundedCornerShape(ToolboxRailCorner),
        tonalElevation = ToolboxElevation,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = Spacing.xs, horizontal = ToolboxRailHorizontalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            ToolboxAction.entries.forEach { action ->
                ToolboxActionButton(
                    action = action,
                    enabled = action in enabledActions,
                    isAudioMuted = isAudioMuted,
                    onClick = {
                        onOffsetChange?.invoke(currentOffset)
                        onAction(action)
                    }
                )
            }
            if (onDisconnect != null) {
                ToolboxDisconnectSection(
                    onClick = {
                        onOffsetChange?.invoke(currentOffset)
                        onDisconnect()
                    }
                )
            }
        }
    }
}

@Composable
private fun ToolboxDisconnectSection(onClick: () -> Unit) {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = Spacing.xs),
        color = VeloCastTheme.colors.onHudScrim.copy(alpha = DIVIDER_ALPHA)
    )
    ToolboxRailButton(
        iconRes = VeloCastIcons.CloudOff,
        label = stringResource(R.string.vc_toolbox_disconnect),
        enabled = true,
        contentColor = lerp(
            VeloCastTheme.colors.onHudScrim,
            MaterialTheme.colorScheme.error,
            DISCONNECT_TINT_WEIGHT
        ),
        onClick = onClick
    )
}

@Composable
private fun ToolboxActionButton(
    action: ToolboxAction,
    enabled: Boolean,
    isAudioMuted: Boolean,
    onClick: () -> Unit
) {
    val spec = toolboxSpecFor(action, isAudioMuted)
    val label = stringResource(spec.labelRes)
    val stateDesc = if (action == ToolboxAction.AudioMute) {
        stringResource(
            if (isAudioMuted) {
                R.string.vc_toolbox_audio_state_muted
            } else {
                R.string.vc_toolbox_audio_state_unmuted
            }
        )
    } else {
        null
    }
    val containerColor = if (action == ToolboxAction.AudioMute && enabled && isAudioMuted) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MUTED_CONTAINER_ALPHA)
    } else {
        Color.Transparent
    }
    val contentColor = if (enabled) {
        VeloCastTheme.colors.onHudScrim
    } else {
        VeloCastTheme.colors.onHudScrim.copy(alpha = DISABLED_ALPHA)
    }
    ToolboxRailButton(
        iconRes = spec.iconRes,
        label = label,
        stateDesc = stateDesc,
        enabled = enabled,
        containerColor = containerColor,
        contentColor = contentColor,
        onClick = onClick
    )
}

@Composable
private fun ToolboxRailButton(
    @DrawableRes iconRes: Int,
    label: String,
    enabled: Boolean,
    contentColor: Color,
    onClick: () -> Unit,
    stateDesc: String? = null,
    containerColor: Color = Color.Transparent
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(ToolboxItemCorner),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
            .focusable()
            .semantics {
                contentDescription = label
                if (stateDesc != null) {
                    stateDescription = stateDesc
                }
            }
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxIconSize)
            )
        }
    }
}

private fun toolboxDragModifier(
    onOffsetChange: ((IntOffset) -> Unit)?,
    dragBounds: IntSize?,
    sheetSize: IntSize,
    currentOffset: () -> IntOffset,
    onOffsetUpdated: (IntOffset) -> Unit
): Modifier = if (onOffsetChange != null) {
    Modifier.pointerInput(onOffsetChange, dragBounds, sheetSize) {
        detectDragGestures(
            onDragEnd = { onOffsetChange(currentOffset()) }
        ) { change, dragAmount ->
            change.consume()
            val raw = currentOffset() + IntOffset(
                dragAmount.x.roundToInt(),
                dragAmount.y.roundToInt()
            )
            onOffsetUpdated(clampToolboxOffset(raw, dragBounds, sheetSize))
        }
    }
} else {
    Modifier
}

private fun clampToolboxOffset(
    raw: IntOffset,
    dragBounds: IntSize?,
    sheetSize: IntSize
): IntOffset {
    if (dragBounds == null) return raw
    val maxX = (dragBounds.width - sheetSize.width).coerceAtLeast(0)
    val maxY = (dragBounds.height - sheetSize.height).coerceAtLeast(0)
    return IntOffset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
}
