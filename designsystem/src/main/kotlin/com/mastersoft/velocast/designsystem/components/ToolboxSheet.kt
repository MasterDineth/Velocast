package com.mastersoft.velocast.designsystem.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastMotion
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics

private val ToolboxPopoverWidth = 248.dp
private val ToolboxPopoverLargeFontWidth = 280.dp
private val ToolboxTileCorner = 16.dp
private val ToolboxTileMinHeight = 56.dp
private val ToolboxIconSize = 20.dp
private val ToolboxFooterIconSize = 18.dp
private val ToolboxBorderWidth = 1.dp
private val ToolboxStatusDotSize = 7.dp
private val ToolboxStatusDotInset = 9.dp
private val ToolboxElevation = 6.dp
private const val HANDLE_BORDER_ALPHA = 0.18f
private const val POPOVER_BORDER_ALPHA = 0.14f
private const val TILE_SURFACE_ALPHA = 0.10f
private const val CLOSE_SURFACE_ALPHA = 0.12f
private const val DISABLED_ALPHA = 0.38f
private const val DIVIDER_ALPHA = 0.16f
private const val DISCONNECT_CONTAINER_ALPHA = 0.28f
private const val DISCONNECT_CONTENT_TINT_WEIGHT = 0.35f
private const val RECORDING_CONTAINER_ALPHA = 0.32f
private const val RECORDING_CONTENT_TINT_WEIGHT = 0.35f
private const val MUTED_CONTAINER_ALPHA = 0.36f
private const val TRANSITION_INITIAL_SCALE = 0.92f
private const val TWO_COLUMNS = 2
private const val THREE_COLUMNS = 3
private const val FOUR_ITEMS = 4
private const val LARGE_FONT_SCALE_THRESHOLD = 1.5f

/**
 * Compact, collapsible Material 3 Expressive floating mirror control dock.
 *
 * When [expanded] is `false`, renders a draggable edge-snapping 48 dp pill handle with an optional
 * live status indicator. When [expanded] is `true`, opens a compact grouped tonal icon-tile
 * popover with quick navigation/media controls, device utilities, a Disconnect pill, and a
 * collapse button.
 */
@Composable
fun ToolboxSheet(
    onAction: (ToolboxAction) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    savedOffset: IntOffset = IntOffset.Zero,
    onOffsetChange: ((IntOffset) -> Unit)? = null,
    dragBounds: IntSize? = null,
    endAlignedBounds: Boolean = false,
    visibleActions: Set<ToolboxAction> = ToolboxAction.entries.toSet(),
    enabledActions: Set<ToolboxAction> = visibleActions,
    isAudioMuted: Boolean = false,
    isRecording: Boolean = false,
    showStatusDot: Boolean = false,
    onDisconnect: (() -> Unit)? = null
) {
    val haptics = rememberVeloCastHaptics()
    val motion = VeloCastTheme.motion
    var currentOffset by remember(savedOffset) { mutableStateOf(savedOffset) }
    var sheetSize by remember { mutableStateOf(IntSize.Zero) }
    val effectiveOffset = clampToolboxOffset(currentOffset, dragBounds, sheetSize, endAlignedBounds)
    val dragModifier = toolboxDragModifier(
        onOffsetChange = onOffsetChange,
        dragBounds = dragBounds,
        sheetSize = sheetSize,
        expanded = expanded,
        endAlignedBounds = endAlignedBounds,
        currentOffset = { currentOffset },
        onOffsetUpdated = { currentOffset = it }
    )
    Box(
        modifier = modifier
            .onSizeChanged { sheetSize = it }
            .offset { effectiveOffset }
            .then(dragModifier)
    ) {
        ToolboxAnimatedDock(
            expanded = expanded,
            motion = motion,
            visibleActions = visibleActions,
            enabledActions = enabledActions,
            isAudioMuted = isAudioMuted,
            isRecording = isRecording,
            showStatusDot = showStatusDot,
            onAction = { action ->
                haptics.tick()
                onOffsetChange?.invoke(currentOffset)
                onAction(action)
            },
            onDisconnect = onDisconnect?.let { cb ->
                {
                    haptics.tick()
                    onOffsetChange?.invoke(currentOffset)
                    cb()
                }
            },
            onExpandedChange = onExpandedChange?.let { cb ->
                { nextExpanded ->
                    haptics.tick()
                    cb(nextExpanded)
                }
            }
        )
    }
}

@Composable
private fun ToolboxAnimatedDock(
    expanded: Boolean,
    motion: VeloCastMotion,
    visibleActions: Set<ToolboxAction>,
    enabledActions: Set<ToolboxAction>,
    isAudioMuted: Boolean,
    isRecording: Boolean,
    showStatusDot: Boolean,
    onAction: (ToolboxAction) -> Unit,
    onDisconnect: (() -> Unit)?,
    onExpandedChange: ((Boolean) -> Unit)?
) {
    AnimatedContent(
        targetState = expanded,
        transitionSpec = { toolboxTransitionSpec(motion) },
        contentAlignment = Alignment.CenterEnd,
        label = "toolbox_dock_state"
    ) { isExpanded ->
        if (isExpanded) {
            ToolboxExpandedPopover(
                visibleActions = visibleActions,
                enabledActions = enabledActions,
                isAudioMuted = isAudioMuted,
                isRecording = isRecording,
                onAction = onAction,
                onDisconnect = onDisconnect,
                onCollapse = onExpandedChange?.let { cb -> { cb(false) } }
            )
        } else {
            ToolboxCollapsedHandle(
                showStatusDot = showStatusDot,
                isRecording = isRecording,
                onClick = { onExpandedChange?.invoke(true) }
            )
        }
    }
}

@Composable
private fun ToolboxCollapsedHandle(
    showStatusDot: Boolean,
    isRecording: Boolean,
    onClick: () -> Unit
) {
    val toggleLabel = stringResource(R.string.vc_toolbox_toggle_description)
    val collapsedState = stringResource(
        if (isRecording) {
            R.string.vc_toolbox_handle_state_recording
        } else {
            R.string.vc_toolbox_handle_state_collapsed
        }
    )
    Surface(
        onClick = onClick,
        modifier = Modifier
            .size(Spacing.minTouchTarget)
            .focusable()
            .semantics {
                contentDescription = toggleLabel
                stateDescription = collapsedState
            },
        shape = CircleShape,
        tonalElevation = ToolboxElevation,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim,
        border = BorderStroke(
            width = ToolboxBorderWidth,
            color = VeloCastTheme.colors.onHudScrim.copy(alpha = HANDLE_BORDER_ALPHA)
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(VeloCastIcons.Tune),
                contentDescription = null,
                modifier = Modifier.size(ToolboxIconSize)
            )
            if (isRecording || showStatusDot) {
                val dotColor = if (isRecording) {
                    MaterialTheme.colorScheme.error
                } else {
                    VeloCastTheme.colors.success
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = ToolboxStatusDotInset, end = ToolboxStatusDotInset)
                        .size(ToolboxStatusDotSize)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}

@Composable
private fun ToolboxExpandedPopover(
    visibleActions: Set<ToolboxAction>,
    enabledActions: Set<ToolboxAction>,
    isAudioMuted: Boolean,
    isRecording: Boolean,
    onAction: (ToolboxAction) -> Unit,
    onDisconnect: (() -> Unit)?,
    onCollapse: (() -> Unit)?
) {
    val sheetLabel = stringResource(R.string.vc_toolbox_sheet_label)
    val largeFont = LocalDensity.current.fontScale >= LARGE_FONT_SCALE_THRESHOLD
    val popoverWidth = if (largeFont) ToolboxPopoverLargeFontWidth else ToolboxPopoverWidth
    val primary = ToolboxPrimaryActions.filter { it in visibleActions }
    val utilities = ToolboxUtilityActions.filter { it in visibleActions }

    Surface(
        modifier = Modifier
            .width(popoverWidth)
            .semantics { contentDescription = sheetLabel },
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = ToolboxElevation,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim,
        border = BorderStroke(
            width = ToolboxBorderWidth,
            color = VeloCastTheme.colors.onHudScrim.copy(alpha = POPOVER_BORDER_ALPHA)
        )
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            if (primary.isNotEmpty()) {
                ToolboxActionGrid(primary, enabledActions, isAudioMuted, isRecording, onAction)
            }
            if (primary.isNotEmpty() && utilities.isNotEmpty()) {
                HorizontalDivider(
                    color = VeloCastTheme.colors.onHudScrim.copy(alpha = DIVIDER_ALPHA)
                )
            }
            if (utilities.isNotEmpty()) {
                ToolboxActionGrid(utilities, enabledActions, isAudioMuted, isRecording, onAction)
            }
            if (onDisconnect != null || onCollapse != null) {
                ToolboxFooterRow(onDisconnect = onDisconnect, onCollapse = onCollapse)
            }
        }
    }
}

@Composable
private fun ToolboxActionGrid(
    actions: List<ToolboxAction>,
    enabledActions: Set<ToolboxAction>,
    isAudioMuted: Boolean,
    isRecording: Boolean,
    onAction: (ToolboxAction) -> Unit
) {
    val largeFont = LocalDensity.current.fontScale >= LARGE_FONT_SCALE_THRESHOLD
    val columns = if (largeFont || actions.size == TWO_COLUMNS || actions.size == FOUR_ITEMS) {
        TWO_COLUMNS
    } else {
        THREE_COLUMNS
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        actions.chunked(columns).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                rowActions.forEach { action ->
                    ToolboxActionTile(
                        action = action,
                        enabled = action in enabledActions,
                        isAudioMuted = isAudioMuted,
                        isRecording = isRecording,
                        onClick = { onAction(action) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolboxActionTile(
    action: ToolboxAction,
    enabled: Boolean,
    isAudioMuted: Boolean,
    isRecording: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spec = toolboxActionSpec(action, isAudioMuted, isRecording)
    val fullLabel = stringResource(spec.labelRes)
    val shortLabel = stringResource(spec.shortLabelRes)
    val stateDesc = toolboxActionStateDescriptionRes(action, isAudioMuted, isRecording)?.let {
        stringResource(it)
    }
    val (containerColor, contentColor) = toolboxActionColors(
        action = action,
        enabled = enabled,
        isAudioMuted = isAudioMuted,
        isRecording = isRecording
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(ToolboxTileCorner),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = ToolboxTileMinHeight)
            .focusable()
            .semantics {
                contentDescription = fullLabel
                if (stateDesc != null) stateDescription = stateDesc
            }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.xxs, vertical = Spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs, Alignment.CenterVertically)
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxIconSize)
            )
            Text(
                text = shortLabel,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun toolboxActionColors(
    action: ToolboxAction,
    enabled: Boolean,
    isAudioMuted: Boolean,
    isRecording: Boolean
): Pair<Color, Color> {
    val containerColor = when {
        action == ToolboxAction.Record && enabled && isRecording ->
            MaterialTheme.colorScheme.error.copy(alpha = RECORDING_CONTAINER_ALPHA)

        action == ToolboxAction.AudioMute && enabled && isAudioMuted ->
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MUTED_CONTAINER_ALPHA)

        else -> VeloCastTheme.colors.onHudScrim.copy(alpha = TILE_SURFACE_ALPHA)
    }
    val contentColor = when {
        !enabled -> VeloCastTheme.colors.onHudScrim.copy(alpha = DISABLED_ALPHA)

        action == ToolboxAction.Record && isRecording -> lerp(
            VeloCastTheme.colors.onHudScrim,
            MaterialTheme.colorScheme.error,
            RECORDING_CONTENT_TINT_WEIGHT
        )

        else -> VeloCastTheme.colors.onHudScrim
    }
    return containerColor to contentColor
}

@Composable
private fun ToolboxFooterRow(onDisconnect: (() -> Unit)?, onCollapse: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onDisconnect != null) {
            ToolboxDisconnectPill(onClick = onDisconnect, modifier = Modifier.weight(1f))
        }
        if (onCollapse != null) {
            ToolboxCollapseButton(onClick = onCollapse)
        }
    }
}

@Composable
private fun ToolboxDisconnectPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val disconnectLabel = stringResource(R.string.vc_toolbox_disconnect)
    val disconnectContent = lerp(
        VeloCastTheme.colors.onHudScrim,
        MaterialTheme.colorScheme.error,
        DISCONNECT_CONTENT_TINT_WEIGHT
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.error.copy(alpha = DISCONNECT_CONTAINER_ALPHA),
        contentColor = disconnectContent,
        modifier = modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .focusable()
            .semantics { contentDescription = disconnectLabel }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.CloudOff),
                contentDescription = null,
                modifier = Modifier.size(ToolboxFooterIconSize)
            )
            Text(
                text = disconnectLabel,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ToolboxCollapseButton(onClick: () -> Unit) {
    val collapseLabel = stringResource(R.string.vc_toolbox_collapse)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = VeloCastTheme.colors.onHudScrim.copy(alpha = CLOSE_SURFACE_ALPHA),
        contentColor = VeloCastTheme.colors.onHudScrim,
        modifier = Modifier
            .size(Spacing.minTouchTarget)
            .focusable()
            .semantics { contentDescription = collapseLabel }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(VeloCastIcons.Close),
                contentDescription = null,
                modifier = Modifier.size(ToolboxFooterIconSize)
            )
        }
    }
}

private fun toolboxTransitionSpec(motion: VeloCastMotion): ContentTransform =
    if (motion.reduceMotion) {
        ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = ExitTransition.None,
            sizeTransform = SizeTransform(clip = false)
        )
    } else {
        val duration = motion.shortDurationMs
        ContentTransform(
            targetContentEnter = fadeIn(tween(duration)) + scaleIn(
                initialScale = TRANSITION_INITIAL_SCALE,
                animationSpec = tween(duration)
            ),
            initialContentExit = fadeOut(tween(duration)) + scaleOut(
                targetScale = TRANSITION_INITIAL_SCALE,
                animationSpec = tween(duration)
            ),
            sizeTransform = SizeTransform(clip = false)
        )
    }
