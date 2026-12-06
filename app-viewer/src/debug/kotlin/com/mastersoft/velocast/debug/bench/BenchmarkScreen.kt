package com.mastersoft.velocast.debug.bench

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.bench.BenchmarkCellSummary
import com.mastersoft.velocast.designsystem.theme.Spacing
import java.util.Locale

private val PREVIEW_SURFACE_HEIGHT = 220.dp
private const val US_PER_MS = 1_000.0

@Composable
internal fun BenchmarkScreen(
    uiState: BenchmarkUiState,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onDurationChanged: (String) -> Unit,
    onSecretChanged: (String) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSurfaceChanged: (Surface?) -> Unit
) {
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.bench_screen_title),
                style = MaterialTheme.typography.headlineSmall
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PREVIEW_SURFACE_HEIGHT)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                BenchmarkSurfaceView(onSurfaceChanged = onSurfaceChanged)
            }
            StatusSection(uiState)
            if (!uiState.isRunning) {
                ConfigInputs(
                    uiState = uiState,
                    onHostChanged = onHostChanged,
                    onPortChanged = onPortChanged,
                    onDurationChanged = onDurationChanged,
                    onSecretChanged = onSecretChanged
                )
            }
            ActionRow(isRunning = uiState.isRunning, onStart = onStart, onStop = onStop)
            SummaryList(summaries = uiState.summaries, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun BenchmarkSurfaceView(onSurfaceChanged: (Surface?) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            SurfaceView(ctx).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        onSurfaceChanged(holder.surface)
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int
                    ) {
                        onSurfaceChanged(holder.surface)
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        onSurfaceChanged(null)
                    }
                })
            }
        }
    )
}

@Composable
private fun StatusSection(uiState: BenchmarkUiState) {
    val statusText = when {
        uiState.errorMessage != null ->
            stringResource(R.string.bench_status_error, uiState.errorMessage)

        uiState.isRunning -> stringResource(
            R.string.bench_status_running,
            uiState.activeCellIndex,
            uiState.totalCells,
            uiState.activeCellId
        )

        uiState.summaries.isNotEmpty() ->
            stringResource(R.string.bench_status_done, uiState.summaries.size)

        else -> stringResource(R.string.bench_status_idle)
    }
    Text(text = statusText, style = MaterialTheme.typography.bodyMedium)
    uiState.exportDirPath?.let { path ->
        Text(
            text = stringResource(R.string.bench_export_dir_format, path),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ConfigInputs(
    uiState: BenchmarkUiState,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onDurationChanged: (String) -> Unit,
    onSecretChanged: (String) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = uiState.host,
            onValueChange = onHostChanged,
            label = { Text(stringResource(R.string.bench_host_label)) },
            singleLine = true,
            modifier = Modifier.weight(2f)
        )
        OutlinedTextField(
            value = uiState.portText,
            onValueChange = onPortChanged,
            label = { Text(stringResource(R.string.bench_port_label)) },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = uiState.durationText,
            onValueChange = onDurationChanged,
            label = { Text(stringResource(R.string.bench_duration_label)) },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }
    OutlinedTextField(
        value = uiState.secretHex,
        onValueChange = onSecretChanged,
        label = { Text(stringResource(R.string.bench_secret_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ActionRow(isRunning: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Button(onClick = onStart, enabled = !isRunning) {
            Text(stringResource(R.string.bench_start_button))
        }
        OutlinedButton(onClick = onStop, enabled = isRunning) {
            Text(stringResource(R.string.bench_stop_button))
        }
    }
}

@Composable
private fun SummaryList(summaries: List<BenchmarkCellSummary>, modifier: Modifier = Modifier) {
    if (summaries.isEmpty()) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(R.string.bench_summary_heading),
            style = MaterialTheme.typography.titleMedium
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(summaries, key = { it.config.id }) { row ->
                SummaryCard(row)
            }
        }
    }
}

@Composable
private fun SummaryCard(row: BenchmarkCellSummary) {
    val e2eP50 = row.medianE2eUs?.let { String.format(Locale.US, "%.1f", it / US_PER_MS) } ?: "n/a"
    val e2eP95 = row.p95E2eUs?.let { String.format(Locale.US, "%.1f", it / US_PER_MS) } ?: "n/a"
    val metricsLine = String.format(
        Locale.US,
        "%.1f fps | %.2f Mbps | e2e p50=%sms p95=%sms | drops=%d | %.1f°C %s",
        row.achievedFps,
        row.throughputMbps,
        e2eP50,
        e2eP95,
        row.droppedFrames,
        row.peakBatteryTempC,
        row.peakThermalStatus
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.sm)) {
            Text(text = row.config.id, style = MaterialTheme.typography.labelLarge)
            Text(text = metricsLine, style = MaterialTheme.typography.bodySmall)
        }
    }
}
