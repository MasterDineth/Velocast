package com.mastersoft.velocast.debug.bench

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.client.bench.BenchmarkCellConfig
import com.mastersoft.velocast.client.bench.BenchmarkCellSummary
import com.mastersoft.velocast.client.bench.BenchmarkMatrices
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class BenchmarkUiState(
    val host: String = "192.168.31.109",
    val portText: String = "27183",
    val durationText: String = BenchmarkCellConfig.DEFAULT_DURATION_SEC.toString(),
    val secretHex: String = "",
    val isRunning: Boolean = false,
    val activeCellIndex: Int = 0,
    val totalCells: Int = 0,
    val activeCellId: String = "",
    val errorMessage: String? = null,
    val exportDirPath: String? = null,
    val summaries: List<BenchmarkCellSummary> = emptyList()
)

internal class BenchmarkViewModel(application: Application) : AndroidViewModel(application) {
    private val runner = BenchmarkRunner(application)
    private val mutableState = MutableStateFlow(BenchmarkUiState())
    val uiState: StateFlow<BenchmarkUiState> = mutableState.asStateFlow()

    private val surfaceFlow = MutableStateFlow<Surface?>(null)
    private var activeJob: Job? = null
    private var autoStarted = false

    fun onSurfaceAvailable(surface: Surface?) {
        surfaceFlow.value = surface?.takeIf { it.isValid }
    }

    fun updateHost(value: String) = mutableState.update { it.copy(host = value) }

    fun updatePort(value: String) = mutableState.update { it.copy(portText = value) }

    fun updateDuration(value: String) = mutableState.update { it.copy(durationText = value) }

    fun updateSecretHex(value: String) = mutableState.update { it.copy(secretHex = value) }

    fun startAutomatedIfNeeded(
        autoStart: Boolean,
        host: String?,
        port: Int,
        runId: String?,
        durationSec: Int,
        cellsSpec: String?
    ) {
        if (!autoStart || autoStarted || host.isNullOrBlank()) return
        autoStarted = true
        val cells = if (!cellsSpec.isNullOrBlank()) {
            BenchmarkCellConfig.parseList(cellsSpec, durationSec)
        } else {
            BenchmarkMatrices.standardMatrix(durationSec)
        }
        val effectiveRunId = runId?.takeIf { it.isNotBlank() }
            ?: "auto-${System.currentTimeMillis()}"
        mutableState.update {
            it.copy(
                host = host,
                portText = port.toString(),
                durationText = durationSec.toString()
            )
        }
        launchRun(
            BenchmarkRunRequest(
                host = host,
                port = port,
                runId = effectiveRunId,
                cells = cells,
                secretHexOverride = null
            )
        )
    }

    fun startInteractiveStandardMatrix() {
        val current = mutableState.value
        val duration = current.durationText.toIntOrNull()?.coerceAtLeast(1)
            ?: BenchmarkCellConfig.DEFAULT_DURATION_SEC
        val port = current.portText.toIntOrNull() ?: DEFAULT_PORT
        val secret = current.secretHex.trim()
        launchRun(
            BenchmarkRunRequest(
                host = current.host.trim(),
                port = port,
                runId = "ui-${System.currentTimeMillis()}",
                cells = BenchmarkMatrices.standardMatrix(duration),
                secretHexOverride = secret
            )
        )
    }

    fun stopBenchmark() {
        activeJob?.cancel()
        mutableState.update { it.copy(isRunning = false) }
    }

    private fun launchRun(request: BenchmarkRunRequest) {
        activeJob?.cancel()
        mutableState.update {
            it.copy(
                isRunning = true,
                errorMessage = null,
                summaries = emptyList(),
                activeCellIndex = 0,
                totalCells = request.cells.size,
                activeCellId = request.cells.firstOrNull()?.id.orEmpty()
            )
        }
        activeJob = viewModelScope.launch {
            try {
                val (dir, results) = runner.run(
                    request = request,
                    surfaceFlow = surfaceFlow,
                    onProgress = { progress ->
                        mutableState.update {
                            it.copy(
                                activeCellIndex = progress.cellIndex,
                                totalCells = progress.totalCells,
                                activeCellId = progress.activeCellId,
                                exportDirPath = progress.outputDirPath
                            )
                        }
                    }
                )
                mutableState.update {
                    it.copy(
                        isRunning = false,
                        exportDirPath = dir.absolutePath,
                        summaries = results
                    )
                }
            } catch (_: CancellationException) {
                mutableState.update { it.copy(isRunning = false) }
            } catch (e: IOException) {
                mutableState.update {
                    it.copy(isRunning = false, errorMessage = e.message ?: "IO error")
                }
            } catch (e: IllegalStateException) {
                mutableState.update {
                    it.copy(isRunning = false, errorMessage = e.message ?: "Session error")
                }
            } catch (e: IllegalArgumentException) {
                mutableState.update {
                    it.copy(isRunning = false, errorMessage = e.message ?: "Invalid parameters")
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_PORT = 27183
    }
}
