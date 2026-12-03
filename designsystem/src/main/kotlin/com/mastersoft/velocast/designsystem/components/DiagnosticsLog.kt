package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val LogViewportMinHeight = 140.dp
private val LogViewportMaxHeight = 260.dp
private val LogActionIconSize = 18.dp
private val LogEntryIconSize = 16.dp

/**
 * Filterable diagnostics log severity.
 */
enum class LogLevel {
    All,
    Info,
    Warning,
    Error
}

/**
 * Single redacted entry displayed inside [DiagnosticsLog].
 */
@Immutable
data class DiagnosticLogEntry(
    val id: String,
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

/**
 * Scrollable, filterable diagnostics log viewer with Copy and Share actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsLog(
    entries: List<DiagnosticLogEntry>,
    onCopy: (List<DiagnosticLogEntry>) -> Unit,
    onShare: (List<DiagnosticLogEntry>) -> Unit,
    modifier: Modifier = Modifier,
    initialFilter: LogLevel = LogLevel.All
) {
    var selectedFilter by rememberSaveable { mutableStateOf(initialFilter) }
    val filtered = if (selectedFilter == LogLevel.All) {
        entries
    } else {
        entries.filter { it.level == selectedFilter }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        LogFilterChips(
            selectedFilter = selectedFilter,
            onSelectFilter = { selectedFilter = it }
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = LogViewportMinHeight, max = LogViewportMaxHeight),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            LogEntriesList(entries = filtered)
        }
        LogActionButtons(
            filteredEntries = filtered,
            onCopy = onCopy,
            onShare = onShare
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogFilterChips(selectedFilter: LogLevel, onSelectFilter: (LogLevel) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        LogLevel.entries.forEach { level ->
            val label = stringResource(
                when (level) {
                    LogLevel.All -> R.string.vc_log_filter_all
                    LogLevel.Info -> R.string.vc_log_filter_info
                    LogLevel.Warning -> R.string.vc_log_filter_warning
                    LogLevel.Error -> R.string.vc_log_filter_error
                }
            )
            FilterChip(
                selected = selectedFilter == level,
                onClick = { onSelectFilter(level) },
                label = { Text(text = label) },
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            )
        }
    }
}

@Composable
private fun LogEntriesList(entries: List<DiagnosticLogEntry>) {
    if (entries.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.vc_log_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            entries.forEachIndexed { index, entry ->
                LogEntryRow(entry = entry)
                if (index < entries.lastIndex) {
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun LogEntryRow(entry: DiagnosticLogEntry) {
    val (iconRes, tint) = logVisualsFor(entry.level)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .padding(top = Spacing.xxs)
                .size(LogEntryIconSize)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.timestamp,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun logVisualsFor(level: LogLevel): Pair<Int, Color> = when (level) {
    LogLevel.Error -> VeloCastIcons.Error to MaterialTheme.colorScheme.error
    LogLevel.Warning -> VeloCastIcons.Warning to VeloCastTheme.colors.warning
    LogLevel.Info, LogLevel.All -> VeloCastIcons.Info to VeloCastTheme.colors.info
}

@Composable
private fun LogActionButtons(
    filteredEntries: List<DiagnosticLogEntry>,
    onCopy: (List<DiagnosticLogEntry>) -> Unit,
    onShare: (List<DiagnosticLogEntry>) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OutlinedButton(
            onClick = { onCopy(filteredEntries) },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Copy),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = Spacing.xs)
                    .size(LogActionIconSize)
            )
            Text(text = stringResource(R.string.vc_log_copy))
        }
        OutlinedButton(
            onClick = { onShare(filteredEntries) },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Share),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = Spacing.xs)
                    .size(LogActionIconSize)
            )
            Text(text = stringResource(R.string.vc_log_share))
        }
    }
}
