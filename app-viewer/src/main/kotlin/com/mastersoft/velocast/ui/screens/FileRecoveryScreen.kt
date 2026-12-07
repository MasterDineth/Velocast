package com.mastersoft.velocast.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AndroidSafRecoveryDestinationFactory
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.RescuePreset
import com.mastersoft.velocast.ui.viewmodel.formatByteSize

/** Stateful File & Photo Recovery destination wired to [FileRecoveryViewModel] and SAF (`S18A`). */
@Composable
fun FileRecoveryScreen(
    viewModel: FileRecoveryViewModel,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            val label = AndroidSafRecoveryDestinationFactory.resolveTreeDisplayName(context, uri)
            viewModel.onAction(FileRecoveryAction.DestinationSelected(uri.toString(), label))
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                FileRecoveryEvent.LaunchOpenDocumentTree -> folderPickerLauncher.launch(null)
                FileRecoveryEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()
                is FileRecoveryEvent.NavigateToAddDevice -> onNavigateToAddDevice(event.option)
                FileRecoveryEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    FileRecoveryContent(
        state = state,
        onAction = viewModel::onAction,
        onThumbnailRequested = viewModel::onThumbnailRequested,
        modifier = modifier
    )
}

/** Stateless File & Photo Recovery screen content (`S18A`). */
@Composable
fun FileRecoveryContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            RescuePresetsSection(
                activePreset = state.activePreset,
                enabled = !state.isScanning &&
                    state.transferPhase != RecoveryTransferPhase.TRANSFERRING,
                onSelectPreset = { onAction(FileRecoveryAction.SelectPreset(it)) }
            )
            DestinationFolderCard(
                destinationLabel = state.destinationLabel,
                onChooseDestination = { onAction(FileRecoveryAction.ChooseDestination) }
            )
            TransferStatusBanner(state = state, onAction = onAction)
            if (state.items.isNotEmpty()) {
                SelectionToolbar(state = state, onAction = onAction)
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            RecoveryBodyContent(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested
            )
        }

        if (state.items.isNotEmpty() &&
            state.transferPhase != RecoveryTransferPhase.TRANSFERRING
        ) {
            RecoveryBottomActionBar(state = state, onAction = onAction)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RescuePresetsSection(
    activePreset: RescuePreset?,
    enabled: Boolean,
    onSelectPreset: (RescuePreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(R.string.file_recovery_presets_heading),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            PresetChip(
                title = stringResource(R.string.file_recovery_preset_photos_title),
                subtitle = stringResource(R.string.file_recovery_preset_photos_paths),
                selected = activePreset == RescuePreset.PHOTOS_AND_VIDEOS,
                enabled = enabled,
                onClick = { onSelectPreset(RescuePreset.PHOTOS_AND_VIDEOS) }
            )
            PresetChip(
                title = stringResource(R.string.file_recovery_preset_docs_title),
                subtitle = stringResource(R.string.file_recovery_preset_docs_paths),
                selected = activePreset == RescuePreset.DOWNLOADS_AND_DOCUMENTS,
                enabled = enabled,
                onClick = { onSelectPreset(RescuePreset.DOWNLOADS_AND_DOCUMENTS) }
            )
            PresetChip(
                title = stringResource(R.string.file_recovery_preset_messaging_title),
                subtitle = stringResource(R.string.file_recovery_preset_messaging_paths),
                selected = activePreset == RescuePreset.MESSAGING_MEDIA,
                enabled = enabled,
                onClick = { onSelectPreset(RescuePreset.MESSAGING_MEDIA) }
            )
        }
    }
}

@Composable
private fun PresetChip(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget),
        label = {
            Column(modifier = Modifier.padding(vertical = Spacing.xxs)) {
                Text(text = title, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

@Composable
private fun DestinationFolderCard(destinationLabel: String?, onChooseDestination: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = if (destinationLabel != null) {
                    stringResource(R.string.file_recovery_dest_selected, destinationLabel)
                } else {
                    stringResource(R.string.file_recovery_dest_unset)
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            OutlinedButton(
                onClick = onChooseDestination,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(
                    text = stringResource(
                        if (destinationLabel != null) {
                            R.string.file_recovery_change_folder
                        } else {
                            R.string.file_recovery_choose_folder
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun TransferStatusBanner(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    when {
        state.isScanning -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = stringResource(R.string.file_recovery_scanning),
                style = MaterialTheme.typography.bodyMedium
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        state.transferPhase == RecoveryTransferPhase.TRANSFERRING ->
            ActiveTransferCard(state = state, onCancel = {
                onAction(FileRecoveryAction.CancelRecovery)
            })

        state.transferPhase == RecoveryTransferPhase.PAUSED ->
            PausedTransferCard(state.progress.completedFiles, state.progress.totalFiles)

        state.transferPhase == RecoveryTransferPhase.COMPLETED ->
            CompletedTransferCard(state.progress.completedFiles, state.progress.verifiedFiles)

        state.error != null -> ViewerErrorPanel(
            error = state.error,
            onFixAction = { onAction(FileRecoveryAction.ErrorFix(it)) },
            onCopyDiagnostics = {
                onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.CopyDiagnostics))
            }
        )
    }
}

@Composable
private fun ActiveTransferCard(state: FileRecoveryUiState, onCancel: () -> Unit) {
    val progress = state.progress
    val fraction = if (progress.overallTotalBytes > 0L) {
        (progress.overallBytesTransferred.toFloat() / progress.overallTotalBytes.toFloat())
            .coerceIn(0f, 1f)
    } else {
        0f
    }
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(
                        R.string.file_recovery_progress_title,
                        progress.completedFiles + 1,
                        progress.totalFiles.coerceAtLeast(1)
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(
                    R.string.file_recovery_progress_bytes,
                    formatByteSize(progress.overallBytesTransferred),
                    formatByteSize(progress.overallTotalBytes)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (progress.activeFileName.isNotEmpty()) {
                Text(
                    text = progress.activeFileName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionToolbar(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val allSelected = state.selectedCount == state.items.size && state.items.isNotEmpty()
    val nextMode = if (state.viewMode == RecoveryViewMode.GRID) {
        RecoveryViewMode.LIST
    } else {
        RecoveryViewMode.GRID
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(
                R.string.file_recovery_selection_summary,
                state.selectedCount,
                formatByteSize(state.totalSelectedSizeBytes)
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SelectionActionButtons(
                allSelected = allSelected,
                nextMode = nextMode,
                onAction = onAction
            )
        }
    }
}

@Composable
private fun RecoveryBodyContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit
) {
    when {
        state.isScanning -> Box(modifier = Modifier.fillMaxSize())

        state.items.isEmpty() -> Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.md),
            contentAlignment = Alignment.Center
        ) {
            EmptyState(
                message = stringResource(
                    if (state.activePreset == null) {
                        R.string.file_recovery_empty_initial
                    } else {
                        R.string.file_recovery_empty_preset
                    }
                ),
                actionLabel = stringResource(R.string.file_recovery_preset_photos_title),
                onActionClick = {
                    onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
                }
            )
        }

        state.viewMode == RecoveryViewMode.GRID -> RecoveryFilesGrid(
            items = state.items,
            onToggleSelection = { onAction(FileRecoveryAction.ToggleSelection(it)) },
            onThumbnailRequested = onThumbnailRequested
        )

        else -> RecoveryFilesList(
            items = state.items,
            onToggleSelection = { onAction(FileRecoveryAction.ToggleSelection(it)) },
            onThumbnailRequested = onThumbnailRequested
        )
    }
}

@Composable
private fun RecoveryBottomActionBar(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = Spacing.xs
    ) {
        Box(modifier = Modifier.padding(Spacing.md)) {
            if (state.canResumeRecovery) {
                val remaining = state.items.count {
                    it.isSelected && it.transferStatus !is FileItemTransferStatus.Completed
                }
                Button(
                    onClick = { onAction(FileRecoveryAction.ResumeRecovery) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.file_recovery_resume_action, remaining))
                }
            } else {
                Button(
                    onClick = { onAction(FileRecoveryAction.StartRecovery) },
                    enabled = state.canStartRecovery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(
                        text = stringResource(
                            R.string.file_recovery_start_action,
                            state.selectedCount,
                            formatByteSize(state.totalSelectedSizeBytes)
                        )
                    )
                }
            }
        }
    }
}
