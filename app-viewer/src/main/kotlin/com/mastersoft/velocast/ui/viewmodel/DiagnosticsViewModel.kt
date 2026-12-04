package com.mastersoft.velocast.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.DiagnosticsExporter
import com.mastersoft.velocast.ViewerDiagnosticsSnapshot
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Capability support level reported by `:server-core`. */
enum class CapabilitySupportStatus {
    Supported,
    Degraded,
    Unsupported
}

/** Single capability row rendered on `DiagnosticsScreen`. */
@Immutable
data class CapabilityReportRowUi(val name: String, val status: CapabilitySupportStatus)

/** Latency & frame pipeline statistics rendered on `DiagnosticsScreen`. */
@Immutable
data class LatencyStatsUi(
    val medianEndToEndMs: Long? = null,
    val p95EndToEndMs: Long? = null,
    val minRttMs: Long? = null,
    val decodeMs: Long? = null,
    val renderMs: Long? = null,
    val renderedFrames: Long = 0L,
    val droppedFrames: Long = 0L,
    val dataChannelLabel: String? = null
)

/** Immutable UI state for `DiagnosticsScreen` (`S13B`). */
@Immutable
data class DiagnosticsUiState(
    val timeline: List<DiagnosticLogEntry> = emptyList(),
    val lastError: ViewerErrorUiModel? = null,
    val capabilities: List<CapabilityReportRowUi> = emptyList(),
    val latencyStats: LatencyStatsUi = LatencyStatsUi(),
    val redactIpAddresses: Boolean = true
)

/** One-shot events emitted by [DiagnosticsViewModel]. */
sealed interface DiagnosticsEvent {
    data object ShowCopiedFeedback : DiagnosticsEvent
    data object NavigateToRescueGuide : DiagnosticsEvent
    data class NavigateToAddDevice(val option: PairingOption) : DiagnosticsEvent
    data object NavigateToSettings : DiagnosticsEvent
}

/**
 * ViewModel for `DiagnosticsScreen` (`S13B`), exposing session timeline, last error, capability
 * report, latency stats, and Copy/Share export with mandatory secret redaction and optional IP
 * address redaction.
 */
class DiagnosticsViewModel(private val diagnosticsGateway: ViewerDiagnosticsGateway) :
    ViewModel() {
    private val mutableState = MutableStateFlow(DiagnosticsUiState())
    val uiState: StateFlow<DiagnosticsUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<DiagnosticsEvent>(Channel.BUFFERED)
    val events: Flow<DiagnosticsEvent> = eventChannel.receiveAsFlow()

    private var latestSnapshot = ViewerDiagnosticsSnapshot()

    init {
        diagnosticsGateway.refresh()
        viewModelScope.launch {
            combine(
                diagnosticsGateway.snapshot,
                diagnosticsGateway.redactIpAddresses
            ) { snapshot, redactIp ->
                latestSnapshot = snapshot
                mapUiState(snapshot, redactIp)
            }.collect { state ->
                mutableState.value = state
            }
        }
    }

    fun onSetRedactIpAddresses(redact: Boolean) {
        diagnosticsGateway.setRedactIpAddresses(redact)
    }

    fun onCopy(filteredEntries: List<DiagnosticLogEntry>) {
        val report = DiagnosticsExporter.formatReport(
            snapshot = latestSnapshot,
            entries = filteredEntries,
            redactIpAddresses = mutableState.value.redactIpAddresses
        )
        diagnosticsGateway.copyReport(report)
        eventChannel.trySend(DiagnosticsEvent.ShowCopiedFeedback)
    }

    fun onShare(filteredEntries: List<DiagnosticLogEntry>) {
        val report = DiagnosticsExporter.formatReport(
            snapshot = latestSnapshot,
            entries = filteredEntries,
            redactIpAddresses = mutableState.value.redactIpAddresses
        )
        diagnosticsGateway.shareReport(report)
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(DiagnosticsEvent.NavigateToRescueGuide)

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(DiagnosticsEvent.NavigateToAddDevice(PairingOption.USB))

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(DiagnosticsEvent.NavigateToAddDevice(PairingOption.QR))

            ErrorFixAction.OpenUnlockHelper ->
                eventChannel.trySend(DiagnosticsEvent.NavigateToSettings)

            ErrorFixAction.CopyDiagnostics -> onCopy(mutableState.value.timeline)

            else -> Unit
        }
    }

    private fun mapUiState(
        snapshot: ViewerDiagnosticsSnapshot,
        redactIp: Boolean
    ): DiagnosticsUiState {
        val scrubbedTimeline = snapshot.timeline.map { entry ->
            entry.copy(message = DiagnosticsExporter.redact(entry.message, redactIp))
        }
        val mappedError = snapshot.lastError?.let { error ->
            val model = ViewerErrorMapper.map(error)
            model.copy(details = model.details?.let { DiagnosticsExporter.redact(it, redactIp) })
        }
        val capabilities = snapshot.serverCapabilities.entries
            .sortedBy { it.key }
            .map { (name, supported) ->
                val status = when {
                    !supported -> CapabilitySupportStatus.Unsupported
                    name in snapshot.degradedCapabilities -> CapabilitySupportStatus.Degraded
                    else -> CapabilitySupportStatus.Supported
                }
                CapabilityReportRowUi(name = name, status = status)
            }
        val m = snapshot.metrics
        val latencyStats = LatencyStatsUi(
            medianEndToEndMs = m.medianEndToEndUs?.let { it / MICROS_PER_MILLI },
            p95EndToEndMs = m.p95EndToEndUs?.let { it / MICROS_PER_MILLI },
            minRttMs = m.minRttUs?.let { it / MICROS_PER_MILLI },
            decodeMs = if (m.renderedFrames > 0L) m.medianDecodeUs / MICROS_PER_MILLI else null,
            renderMs = if (m.renderedFrames > 0L) m.medianRenderUs / MICROS_PER_MILLI else null,
            renderedFrames = m.renderedFrames,
            droppedFrames = m.droppedFrames,
            dataChannelLabel = m.dataChannelMode?.name
        )
        return DiagnosticsUiState(
            timeline = scrubbedTimeline,
            lastError = mappedError,
            capabilities = capabilities,
            latencyStats = latencyStats,
            redactIpAddresses = redactIp
        )
    }

    private companion object {
        const val MICROS_PER_MILLI = 1_000L
    }
}
