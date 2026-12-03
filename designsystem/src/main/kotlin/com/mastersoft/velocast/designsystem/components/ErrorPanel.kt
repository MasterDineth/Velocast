package com.mastersoft.velocast.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val ErrorIconSize = 24.dp
private val ActionIconSize = 18.dp

/**
 * Plain-language error banner with cause line, one primary fix button, optional secondary action,
 * expandable technical details, and a Copy diagnostics button.
 */
@Composable
fun ErrorPanel(
    causeMessage: String,
    fixLabel: String,
    onFixClick: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    details: String? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    initiallyExpanded: Boolean = false
) {
    var detailsExpanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val durationMs = VeloCastTheme.motion.shortDurationMs

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            ErrorHeader(causeMessage = causeMessage)
            Button(
                onClick = onFixClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = fixLabel)
            }
            if (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null) {
                OutlinedButton(
                    onClick = onSecondaryAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(
                            minWidth = Spacing.minTouchTarget,
                            minHeight = Spacing.minTouchTarget
                        )
                ) {
                    Text(text = secondaryActionLabel)
                }
            }
            ErrorPanelFooter(
                hasDetails = !details.isNullOrBlank(),
                detailsExpanded = detailsExpanded,
                onToggleDetails = { detailsExpanded = !detailsExpanded },
                onCopyDiagnostics = onCopyDiagnostics
            )
            if (!details.isNullOrBlank()) {
                ErrorDetailsSection(
                    details = details,
                    expanded = detailsExpanded,
                    durationMs = durationMs
                )
            }
        }
    }
}

@Composable
private fun ErrorDetailsSection(details: String, expanded: Boolean, durationMs: Int) {
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(tween(durationMs)) + expandVertically(tween(durationMs)),
        exit = fadeOut(tween(durationMs)) + shrinkVertically(tween(durationMs))
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Text(
                text = details,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.sm)
            )
        }
    }
}

@Composable
private fun ErrorHeader(causeMessage: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Icon(
            painter = painterResource(VeloCastIcons.Error),
            contentDescription = stringResource(R.string.vc_error_panel_heading),
            modifier = Modifier
                .size(ErrorIconSize)
                .semantics { heading() }
        )
        Text(
            text = causeMessage,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ErrorPanelFooter(
    hasDetails: Boolean,
    detailsExpanded: Boolean,
    onToggleDetails: () -> Unit,
    onCopyDiagnostics: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        if (hasDetails) {
            TextButton(
                onClick = onToggleDetails,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.vc_error_details_toggle))
                Icon(
                    painter = painterResource(
                        if (detailsExpanded) {
                            VeloCastIcons.ExpandLess
                        } else {
                            VeloCastIcons.ExpandMore
                        }
                    ),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(start = Spacing.xxs)
                        .size(ActionIconSize)
                )
            }
        }
        TextButton(
            onClick = onCopyDiagnostics,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Copy),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = Spacing.xxs)
                    .size(ActionIconSize)
            )
            Text(text = stringResource(R.string.vc_error_copy_diagnostics))
        }
    }
}
