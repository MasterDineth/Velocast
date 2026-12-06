package com.mastersoft.velocast.designsystem.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import kotlin.math.roundToInt

private val ToolboxRailWidth = 64.dp
private val ToolboxRailCorner = 32.dp
private val ToolboxItemCorner = 24.dp
private val ToolboxIconSize = 20.dp
private val ToolboxElevation = 4.dp
private val ToolboxTextGap = 2.dp
private const val DISABLED_ALPHA = 0.38f
private const val DIVIDER_ALPHA = 0.16f
private const val DISCONNECT_TINT_WEIGHT = 0.75f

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
    Screenshot
}

@Immutable
private data class ToolboxActionSpec(@DrawableRes val iconRes: Int, @StringRes val labelRes: Int)

private fun toolboxSpecFor(action: ToolboxAction): ToolboxActionSpec = when (action) {
    ToolboxAction.Back -> ToolboxActionSpec(VeloCastIcons.ArrowBack, R.string.vc_toolbox_back)

    ToolboxAction.Home -> ToolboxActionSpec(VeloCastIcons.Home, R.string.vc_toolbox_home)

    ToolboxAction.Recents -> ToolboxActionSpec(VeloCastIcons.Recents, R.string.vc_toolbox_recents)

    ToolboxAction.Wake -> ToolboxActionSpec(VeloCastIcons.Wake, R.string.vc_toolbox_wake)

    ToolboxAction.ScreenOff ->
        ToolboxActionSpec(VeloCastIcons.ScreenOff, R.string.vc_toolbox_screen_off)

    ToolboxAction.Keyboard ->
        ToolboxActionSpec(VeloCastIcons.Keyboard, R.string.vc_toolbox_keyboard)

    ToolboxAction.Screenshot ->
        ToolboxActionSpec(VeloCastIcons.Screenshot, R.string.vc_toolbox_screenshot)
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
    enabledActions: Set<ToolboxAction> = ToolboxAction.entries.toSet(),
    onDisconnect: (() -> Unit)? = null
) {
    var currentOffset by remember(savedOffset) { mutableStateOf(savedOffset) }
    val sheetLabel = stringResource(R.string.vc_toolbox_sheet_label)

    Surface(
        modifier = modifier
            .width(ToolboxRailWidth)
            .offset { currentOffset }
            .pointerInput(onOffsetChange) {
                detectDragGestures(
                    onDragEnd = { onOffsetChange?.invoke(currentOffset) }
                ) { change, dragAmount ->
                    change.consume()
                    currentOffset += IntOffset(
                        dragAmount.x.roundToInt(),
                        dragAmount.y.roundToInt()
                    )
                }
            }
            .semantics { contentDescription = sheetLabel },
        shape = RoundedCornerShape(ToolboxRailCorner),
        tonalElevation = ToolboxElevation,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = Spacing.xs, horizontal = Spacing.xxs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            ToolboxAction.entries.forEach { action ->
                ToolboxActionButton(
                    action = action,
                    enabled = action in enabledActions,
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
private fun ToolboxActionButton(action: ToolboxAction, enabled: Boolean, onClick: () -> Unit) {
    val spec = toolboxSpecFor(action)
    val label = stringResource(spec.labelRes)
    val contentColor = if (enabled) {
        VeloCastTheme.colors.onHudScrim
    } else {
        VeloCastTheme.colors.onHudScrim.copy(alpha = DISABLED_ALPHA)
    }
    ToolboxRailButton(
        iconRes = spec.iconRes,
        label = label,
        enabled = enabled,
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
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(ToolboxItemCorner),
        color = Color.Transparent,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
            .focusable()
    ) {
        Column(
            modifier = Modifier.padding(vertical = Spacing.xxs, horizontal = ToolboxTextGap),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ToolboxTextGap)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxIconSize)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
