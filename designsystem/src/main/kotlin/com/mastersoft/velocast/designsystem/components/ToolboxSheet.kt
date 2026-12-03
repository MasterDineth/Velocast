package com.mastersoft.velocast.designsystem.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import kotlin.math.roundToInt

private val ToolboxButtonMinWidth = 88.dp
private val ToolboxButtonMinHeight = 56.dp
private val ToolboxIconSize = 20.dp
private val ToolboxElevation = 4.dp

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
 * Mirror toolbox sheet with large, keyboard-focusable controls for Back, Home, Recents, Wake,
 * Screen off, Keyboard, and Screenshot. Remembers its position via [savedOffset] and
 * [onOffsetChange].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolboxSheet(
    onAction: (ToolboxAction) -> Unit,
    modifier: Modifier = Modifier,
    savedOffset: IntOffset = IntOffset.Zero,
    onOffsetChange: ((IntOffset) -> Unit)? = null,
    enabledActions: Set<ToolboxAction> = ToolboxAction.entries.toSet()
) {
    var currentOffset by remember(savedOffset) { mutableStateOf(savedOffset) }
    val sheetLabel = stringResource(R.string.vc_toolbox_sheet_label)

    Surface(
        modifier = modifier
            .fillMaxWidth()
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
        shape = MaterialTheme.shapes.large,
        tonalElevation = ToolboxElevation,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        FlowRow(
            modifier = Modifier.padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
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
        }
    }
}

@Composable
private fun ToolboxActionButton(action: ToolboxAction, enabled: Boolean, onClick: () -> Unit) {
    val spec = toolboxSpecFor(action)
    val label = stringResource(spec.labelRes)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .defaultMinSize(
                minWidth = ToolboxButtonMinWidth,
                minHeight = ToolboxButtonMinHeight
            )
            .focusable()
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxIconSize)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
