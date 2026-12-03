package com.mastersoft.velocast.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val ChecklistIconSize = 24.dp
private const val LARGE_FONT_SCALE_THRESHOLD = 1.5f

/**
 * Prerequisite checklist status.
 */
enum class ChecklistStatus {
    Done,
    NeedsAction,
    Optional
}

/**
 * Expandable prerequisite row with status icon, title, one-line reason, optional trailing action,
 * and collapsible fix details.
 */
@Composable
fun ChecklistRow(
    title: String,
    reason: String,
    status: ChecklistStatus,
    modifier: Modifier = Modifier,
    fixInstructions: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    initiallyExpanded: Boolean = false
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val hasExpandableFix = !fixInstructions.isNullOrBlank()
    val statusText = checklistStatusText(status)
    val expandedLabel = stringResource(
        if (expanded) R.string.vc_state_expanded else R.string.vc_state_collapsed
    )
    val rowState = if (hasExpandableFix) {
        stringResource(R.string.vc_checklist_row_state, statusText, expandedLabel)
    } else {
        statusText
    }
    val durationMs = VeloCastTheme.motion.shortDurationMs

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ChecklistMainRow(
                title = title,
                reason = reason,
                status = status,
                hasExpandableFix = hasExpandableFix,
                expanded = expanded,
                rowState = rowState,
                actionLabel = actionLabel,
                onActionClick = onActionClick,
                onToggleExpand = { expanded = !expanded }
            )
            if (hasExpandableFix) {
                AnimatedVisibility(
                    visible = expanded,
                    enter = fadeIn(tween(durationMs)) + expandVertically(tween(durationMs)),
                    exit = fadeOut(tween(durationMs)) + shrinkVertically(tween(durationMs))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = Spacing.md,
                                end = Spacing.md,
                                bottom = Spacing.md
                            ),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        HorizontalDivider()
                        Text(
                            text = fixInstructions.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistMainRow(
    title: String,
    reason: String,
    status: ChecklistStatus,
    hasExpandableFix: Boolean,
    expanded: Boolean,
    rowState: String,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
    onToggleExpand: () -> Unit
) {
    val baseModifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = Spacing.minTouchTarget)
    val rowModifier = if (hasExpandableFix) {
        baseModifier.clickable(
            onClick = onToggleExpand
        )
    } else {
        baseModifier
    }
    val stackActionBelow = LocalDensity.current.fontScale >= LARGE_FONT_SCALE_THRESHOLD

    Row(
        modifier = rowModifier
            .padding(horizontal = Spacing.md, vertical = Spacing.sm)
            .semantics { stateDescription = rowState },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        ChecklistStatusIcon(status = status)
        ChecklistTextColumn(
            title = title,
            reason = reason,
            actionLabel = if (stackActionBelow) actionLabel else null,
            onActionClick = onActionClick,
            modifier = Modifier.weight(1f)
        )
        if (!stackActionBelow && !actionLabel.isNullOrBlank() && onActionClick != null) {
            ChecklistActionButton(label = actionLabel, onClick = onActionClick)
        }
        if (hasExpandableFix) {
            ChecklistExpandButton(
                title = title,
                expanded = expanded,
                onToggleExpand = onToggleExpand
            )
        }
    }
}

@Composable
private fun ChecklistTextColumn(
    title: String,
    reason: String,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Text(
            text = reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!actionLabel.isNullOrBlank() && onActionClick != null) {
            ChecklistActionButton(label = actionLabel, onClick = onActionClick)
        }
    }
}

@Composable
private fun ChecklistActionButton(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(
            minWidth = Spacing.minTouchTarget,
            minHeight = Spacing.minTouchTarget
        )
    ) {
        Text(text = label)
    }
}

@Composable
private fun ChecklistExpandButton(title: String, expanded: Boolean, onToggleExpand: () -> Unit) {
    IconButton(
        onClick = onToggleExpand,
        modifier = Modifier.defaultMinSize(
            minWidth = Spacing.minTouchTarget,
            minHeight = Spacing.minTouchTarget
        )
    ) {
        Icon(
            painter = painterResource(
                if (expanded) VeloCastIcons.ExpandLess else VeloCastIcons.ExpandMore
            ),
            contentDescription = stringResource(
                if (expanded) R.string.vc_checklist_hide_fix else R.string.vc_checklist_toggle_fix,
                title
            )
        )
    }
}

@Composable
private fun ChecklistStatusIcon(status: ChecklistStatus) {
    val (iconRes, tint) = checklistIconAndTint(status)
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(ChecklistIconSize)
    )
}

@Composable
private fun checklistIconAndTint(status: ChecklistStatus): Pair<Int, Color> = when (status) {
    ChecklistStatus.Done -> VeloCastIcons.CheckCircle to VeloCastTheme.colors.success
    ChecklistStatus.NeedsAction -> VeloCastIcons.Warning to VeloCastTheme.colors.warning
    ChecklistStatus.Optional -> VeloCastIcons.Optional to VeloCastTheme.colors.info
}

@Composable
private fun checklistStatusText(status: ChecklistStatus): String = stringResource(
    when (status) {
        ChecklistStatus.Done -> R.string.vc_checklist_state_done
        ChecklistStatus.NeedsAction -> R.string.vc_checklist_state_needs_action
        ChecklistStatus.Optional -> R.string.vc_checklist_state_optional
    }
)
