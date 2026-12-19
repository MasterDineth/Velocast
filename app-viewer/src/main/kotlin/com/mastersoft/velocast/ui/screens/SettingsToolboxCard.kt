package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.components.toolboxActionSpec
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState

private val ToolboxChipIconSize = 18.dp
private val ToolboxChipActionIconSize = 16.dp

/** S18B Mirror toolbox customization card rendered inside Recording, Overlay & Toolbox. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MirrorToolboxCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val totalCount = ToolboxAction.entries.size
    val enabledCount = state.enabledToolboxActions.size
    val isCustomized = enabledCount != totalCount

    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            MirrorToolboxHeader(
                enabledCount = enabledCount,
                totalCount = totalCount,
                isCustomized = isCustomized
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                ToolboxAction.entries.forEach { action ->
                    val enabled = action in state.enabledToolboxActions
                    ToolboxActionToggleChip(
                        action = action,
                        enabled = enabled,
                        onClick = {
                            haptics.tick()
                            onPreferenceAction(
                                SettingsPreferenceAction.SetToolboxActionEnabled(action, !enabled)
                            )
                        }
                    )
                }
            }
            Text(
                text = stringResource(R.string.settings_toolbox_disconnect_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SettingsPillActionButton(
                label = stringResource(R.string.settings_toolbox_reset),
                enabled = isCustomized,
                onClick = { onPreferenceAction(SettingsPreferenceAction.ResetToolboxActions) }
            )
        }
    }
}

@Composable
private fun MirrorToolboxHeader(enabledCount: Int, totalCount: Int, isCustomized: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.settings_toolbox_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_toolbox_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Surface(
            shape = CircleShape,
            color = if (isCustomized) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = if (isCustomized) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            shadowElevation = 0.dp
        ) {
            Text(
                text = stringResource(R.string.settings_toolbox_count, enabledCount, totalCount),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
            )
        }
    }
}

@Composable
private fun ToolboxActionToggleChip(action: ToolboxAction, enabled: Boolean, onClick: () -> Unit) {
    val spec = toolboxActionSpec(action, isAudioMuted = false)
    val label = stringResource(spec.labelRes)
    val stateDesc = stringResource(
        if (enabled) {
            R.string.settings_toolbox_action_added
        } else {
            R.string.settings_toolbox_action_removed
        }
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (enabled) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = if (enabled) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shadowElevation = 0.dp,
        modifier = Modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .semantics {
                toggleableState = ToggleableState(enabled)
                stateDescription = stateDesc
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxChipIconSize)
            )
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            Icon(
                painter = painterResource(
                    if (enabled) VeloCastIcons.Remove else VeloCastIcons.Add
                ),
                contentDescription = null,
                modifier = Modifier.size(ToolboxChipActionIconSize)
            )
        }
    }
}
