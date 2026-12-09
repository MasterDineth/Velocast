package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState

private val SetupIconBoxSize = 48.dp
private val SetupStepCircleSize = 24.dp
private val SetupIconSize = 24.dp
private val SetupStepRadius = 20.dp

@Composable
internal fun RecoverySetupCard(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val hasDevice = state.deviceId.isNotBlank()
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Spacing.md,
                top = Spacing.md,
                end = Spacing.md,
                bottom = Spacing.md + bottomOverlayPadding
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                SetupCardIntro()
                SetupCardSteps(state = state, hasDevice = hasDevice, onAction = onAction)
                val haptics = rememberVeloCastHaptics()
                Button(
                    onClick = {
                        haptics.confirm()
                        onAction(FileRecoveryAction.LoadFiles)
                    },
                    enabled = hasDevice,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(
                        minHeight = Spacing.minTouchTarget
                    )
                ) {
                    Text(
                        text = stringResource(R.string.file_recovery_setup_load_btn),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupCardIntro() {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(SetupIconBoxSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                modifier = Modifier.size(SetupIconSize)
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = stringResource(R.string.file_recovery_setup_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.file_recovery_setup_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SetupCardSteps(
    state: FileRecoveryUiState,
    hasDevice: Boolean,
    onAction: (FileRecoveryAction) -> Unit
) {
    val step1Sub = if (hasDevice) {
        stringResource(
            R.string.file_recovery_setup_step1_sub,
            state.deviceName.ifBlank { stringResource(R.string.file_recovery_choose_phone) },
            resolveSetupMethodLabel(state)
        )
    } else {
        stringResource(R.string.file_recovery_no_devices_empty)
    }
    val step2Sub = state.destinationLabel?.let {
        stringResource(R.string.file_recovery_dest_selected, it)
    } ?: stringResource(R.string.file_recovery_dest_unset)

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SetupStepRow(
            badgeText = if (hasDevice) "✓" else "1",
            done = hasDevice,
            title = stringResource(
                if (hasDevice) {
                    R.string.file_recovery_setup_step1_ready
                } else {
                    R.string.file_recovery_setup_step1_missing
                }
            ),
            subtitle = step1Sub,
            actionLabel = stringResource(
                if (hasDevice) {
                    R.string.file_recovery_setup_step1_switch
                } else {
                    R.string.file_recovery_setup_step1_pair
                }
            )
        ) {
            onAction(
                if (hasDevice) {
                    FileRecoveryAction.OpenDevicePicker
                } else {
                    FileRecoveryAction.ErrorFix(ErrorFixAction.OpenAddDevice)
                }
            )
        }
        SetupStepRow(
            badgeText = "2",
            done = state.destinationLabel != null,
            title = stringResource(R.string.file_recovery_setup_step2_title),
            subtitle = step2Sub,
            actionLabel = stringResource(
                if (state.destinationLabel != null) {
                    R.string.file_recovery_change_folder
                } else {
                    R.string.file_recovery_choose_folder
                }
            )
        ) { onAction(FileRecoveryAction.ChooseDestination) }
    }
}

@Composable
private fun resolveSetupMethodLabel(state: FileRecoveryUiState): String {
    val selected = state.pairedDevices.firstOrNull { it.isSelected } ?: return ""
    return stringResource(
        when (selected.method) {
            LaunchMethod.ADB_WIFI -> R.string.method_wifi
            LaunchMethod.ADB_USB -> R.string.method_usb
            LaunchMethod.SHIZUKU -> R.string.method_shizuku
            LaunchMethod.ROOT -> R.string.method_root
        }
    )
}

@Composable
private fun SetupStepRow(
    badgeText: String,
    done: Boolean,
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val badgeBg = if (done) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val badgeFg = if (done) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        shape = RoundedCornerShape(SetupStepRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = Spacing.sm,
                vertical = Spacing.xs
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Surface(
                shape = CircleShape,
                color = badgeBg,
                contentColor = badgeFg,
                modifier = Modifier.size(SetupStepCircleSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onAction) {
                Text(text = actionLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}
