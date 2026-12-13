package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.boot.BootStatus
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.launcher.root.RootLauncherMetadata
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.protocol.ProtocolV2
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Launch method radio choices surfaced inside Advanced. */
enum class AdvancedLaunchChoice {
    ADB,
    SHIZUKU,
    ROOT
}

/** Immutable UI state for the Advanced screen (`S14`). */
@Immutable
data class AdvancedUiState(
    val selectedChoice: AdvancedLaunchChoice = AdvancedLaunchChoice.ADB,
    val port: Int = ProtocolV2.DEFAULT_PORT,
    val shizukuState: ShizukuState = ShizukuState.NotInstalled,
    val shizukuNextAction: ShizukuNextAction = ShizukuNextAction.INSTALL_SHIZUKU,
    val isShizukuRunning: Boolean = false,
    val shizukuRunningPort: Int? = null,
    val isMdnsAdvertising: Boolean = false,
    val bootStatus: BootStatus = BootStatus(),
    val rootMetadata: RootLauncherMetadata = RootLauncherMetadata(),
    val rootSupervisorState: RootSupervisorState = RootSupervisorState.Idle,
    val isRootRunning: Boolean = false,
    val isRootAutoStartEnabled: Boolean = false,
    val hasRootAccess: Boolean? = null,
    val hasPairedViewer: Boolean = false,
    val pairedViewerName: String? = null,
    val pairedAtEpochMs: Long? = null,
    val deviceId: String = "",
    val logEntries: List<DiagnosticLogEntry> = emptyList(),
    val showRevokeConfirm: Boolean = false,
    val showResetConfirm: Boolean = false,
    val showShizukuGuide: Boolean = false,
    val isBusy: Boolean = false
)

/** Dialog identifiers managed by [AdvancedViewModel]. */
enum class AdvancedDialog {
    REVOKE,
    RESET,
    SHIZUKU_GUIDE
}

/** Diagnostics actions handled by [AdvancedViewModel]. */
sealed interface DiagnosticsAction {
    data object Refresh : DiagnosticsAction
    data object Clear : DiagnosticsAction
    data class Copy(val entries: List<DiagnosticLogEntry>) : DiagnosticsAction
    data class Share(val entries: List<DiagnosticLogEntry>) : DiagnosticsAction
}

/** One-shot side effects emitted by [AdvancedViewModel]. */
sealed interface AdvancedEvent {
    data class OpenUrl(val url: String) : AdvancedEvent
    data class LaunchIntent(val intent: Intent, val fallbackUrl: String) : AdvancedEvent
    data class CopyText(val text: String) : AdvancedEvent
    data class ShareText(val text: String) : AdvancedEvent
    data object NavigateToFirstRun : AdvancedEvent
    data class ShowFeedback(@StringRes val messageRes: Int? = null, val text: String? = null) :
        AdvancedEvent
}

/**
 * ViewModel for Advanced settings: launch method selection (ADB, Shizuku, Root), paired viewer
 * revocation, redacted diagnostics logs, and full setup reset.
 */
class AdvancedViewModel(
    private val statusGateway: HostStatusGateway,
    private val launcherGateway: HostLauncherGateway,
    private val trustGateway: HostTrustAndDiagnosticsGateway,
    private val prefsGateway: HostPrefsGateway,
    autoLoad: Boolean = true
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        buildAdvancedState(
            current = AdvancedUiState(
                hasPairedViewer = trustGateway.hasPairedViewer(),
                pairedViewerName = prefsGateway.pairedViewerName
                    ?: statusGateway.status.value.pairedViewerName,
                pairedAtEpochMs = prefsGateway.pairedAtEpochMs
                    ?: statusGateway.status.value.pairedAtEpochMs,
                deviceId = trustGateway.deviceId()
            ),
            status = statusGateway.status.value
        )
    )
    val uiState: StateFlow<AdvancedUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<AdvancedEvent>(Channel.BUFFERED)
    val events: Flow<AdvancedEvent> = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            statusGateway.status.collectLatest { status ->
                mutableState.update { current ->
                    val paired = trustGateway.hasPairedViewer()
                    buildAdvancedState(current, status).copy(
                        hasPairedViewer = paired,
                        pairedViewerName = if (paired) {
                            prefsGateway.pairedViewerName ?: status.pairedViewerName
                        } else {
                            null
                        },
                        pairedAtEpochMs = if (paired) {
                            prefsGateway.pairedAtEpochMs ?: status.pairedAtEpochMs
                        } else {
                            null
                        }
                    )
                }
            }
        }
        if (autoLoad) {
            onDiagnosticsAction(DiagnosticsAction.Refresh)
        }
    }

    fun selectLaunchMethod(choice: AdvancedLaunchChoice) {
        val port = mutableState.value.port
        val method = when (choice) {
            AdvancedLaunchChoice.ADB -> HostLaunchMethod.ADB_WIFI
            AdvancedLaunchChoice.SHIZUKU -> HostLaunchMethod.SHIZUKU
            AdvancedLaunchChoice.ROOT -> HostLaunchMethod.ROOT
        }
        mutableState.update { it.copy(selectedChoice = choice) }
        viewModelScope.launch {
            launcherGateway.selectLaunchMethod(method, port)
        }
    }

    fun performShizukuAction() {
        val port = mutableState.value.port
        mutableState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val outcome = launcherGateway.performShizukuAction(port)
            mutableState.update { it.copy(isBusy = false) }
            toAdvancedEvent(outcome)?.let { eventChannel.send(it) }
        }
    }

    fun checkRootAndRefresh() {
        mutableState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val granted = launcherGateway.checkRootAccess()
            val logs = trustGateway.readRedactedDiagnostics(includeRootLogs = granted)
            mutableState.update {
                it.copy(hasRootAccess = granted, logEntries = logs, isBusy = false)
            }
        }
    }

    fun toggleRootServer() {
        val port = mutableState.value.port
        mutableState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val result = launcherGateway.toggleRootServer(port)
            val includeRoot = mutableState.value.hasRootAccess == true
            val logs = trustGateway.readRedactedDiagnostics(includeRootLogs = includeRoot)
            mutableState.update { it.copy(isBusy = false, logEntries = logs) }
            result.onFailure { err ->
                eventChannel.send(AdvancedEvent.ShowFeedback(text = err.message))
            }
        }
    }

    fun toggleRootAutoStart(enabled: Boolean) {
        val port = mutableState.value.port
        mutableState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val result = launcherGateway.setRootAutoStart(enabled, port)
            mutableState.update { it.copy(isBusy = false) }
            result.onFailure { err ->
                eventChannel.send(AdvancedEvent.ShowFeedback(text = err.message))
            }
        }
    }

    fun setDialogVisible(dialog: AdvancedDialog, visible: Boolean) {
        mutableState.update { current ->
            when (dialog) {
                AdvancedDialog.REVOKE -> current.copy(showRevokeConfirm = visible)
                AdvancedDialog.RESET -> current.copy(showResetConfirm = visible)
                AdvancedDialog.SHIZUKU_GUIDE -> current.copy(showShizukuGuide = visible)
            }
        }
    }

    fun confirmRevokePairedViewer() {
        mutableState.update { it.copy(showRevokeConfirm = false, isBusy = true) }
        viewModelScope.launch {
            val result = trustGateway.revokePairedViewer()
            mutableState.update {
                val paired = trustGateway.hasPairedViewer()
                it.copy(
                    isBusy = false,
                    hasPairedViewer = paired,
                    pairedViewerName = if (paired) prefsGateway.pairedViewerName else null,
                    pairedAtEpochMs = if (paired) prefsGateway.pairedAtEpochMs else null
                )
            }
            if (result.isSuccess) {
                eventChannel.send(
                    AdvancedEvent.ShowFeedback(messageRes = R.string.advanced_revoked_message)
                )
            } else {
                eventChannel.send(
                    AdvancedEvent.ShowFeedback(text = result.exceptionOrNull()?.message)
                )
            }
        }
    }

    fun confirmResetAll() {
        mutableState.update { it.copy(showResetConfirm = false, isBusy = true) }
        viewModelScope.launch {
            val result = trustGateway.resetAll()
            mutableState.update { it.copy(isBusy = false) }
            if (result.isSuccess) {
                eventChannel.send(AdvancedEvent.NavigateToFirstRun)
            } else {
                eventChannel.send(
                    AdvancedEvent.ShowFeedback(text = result.exceptionOrNull()?.message)
                )
            }
        }
    }

    fun onDiagnosticsAction(action: DiagnosticsAction) {
        viewModelScope.launch {
            when (action) {
                DiagnosticsAction.Refresh -> {
                    val entries = trustGateway.readRedactedDiagnostics(
                        includeRootLogs = mutableState.value.hasRootAccess == true
                    )
                    mutableState.update { it.copy(logEntries = entries) }
                }

                DiagnosticsAction.Clear -> {
                    trustGateway.clearLogs()
                    val entries = trustGateway.readRedactedDiagnostics(includeRootLogs = false)
                    mutableState.update { it.copy(logEntries = entries) }
                    eventChannel.send(
                        AdvancedEvent.ShowFeedback(messageRes = R.string.advanced_logs_cleared)
                    )
                }

                is DiagnosticsAction.Copy -> {
                    eventChannel.send(
                        AdvancedEvent.CopyText(formatDiagnosticEntries(action.entries))
                    )
                    eventChannel.send(
                        AdvancedEvent.ShowFeedback(
                            messageRes = R.string.advanced_diagnostics_copied
                        )
                    )
                }

                is DiagnosticsAction.Share ->
                    eventChannel.send(
                        AdvancedEvent.ShareText(formatDiagnosticEntries(action.entries))
                    )
            }
        }
    }
}

private fun toAdvancedEvent(outcome: ShizukuActionOutcome): AdvancedEvent? = when (outcome) {
    ShizukuActionOutcome.None,
    ShizukuActionOutcome.PermissionRequested -> null

    ShizukuActionOutcome.MissingPairingSecret ->
        AdvancedEvent.ShowFeedback(messageRes = R.string.shizuku_missing_pairing_secret)

    is ShizukuActionOutcome.OpenUrl -> AdvancedEvent.OpenUrl(outcome.url)

    is ShizukuActionOutcome.LaunchIntent ->
        AdvancedEvent.LaunchIntent(outcome.intent, outcome.fallbackUrl)

    is ShizukuActionOutcome.Failed -> AdvancedEvent.ShowFeedback(text = outcome.message)
}

private fun buildAdvancedState(current: AdvancedUiState, status: HostStatus): AdvancedUiState {
    val running = status.serverState as? ServerProcessState.Running
    val shizukuRunning = running?.takeIf { it.method == HostLaunchMethod.SHIZUKU }
    val rootRunning = running?.takeIf { it.method == HostLaunchMethod.ROOT }
    val choice = when (status.method) {
        HostLaunchMethod.SHIZUKU -> AdvancedLaunchChoice.SHIZUKU

        HostLaunchMethod.ROOT -> AdvancedLaunchChoice.ROOT

        HostLaunchMethod.ADB_WIFI,
        HostLaunchMethod.ADB_USB,
        HostLaunchMethod.NONE -> AdvancedLaunchChoice.ADB
    }
    return current.copy(
        selectedChoice = choice,
        port = status.port,
        shizukuState = status.shizukuState,
        shizukuNextAction = status.shizukuNextAction,
        isShizukuRunning = shizukuRunning != null,
        shizukuRunningPort = shizukuRunning?.port,
        isMdnsAdvertising = status.isMdnsAdvertising,
        bootStatus = status.bootStatus,
        rootMetadata = status.rootLauncherMetadata,
        rootSupervisorState = status.rootSupervisorState,
        isRootRunning = rootRunning != null,
        isRootAutoStartEnabled = status.isRootAutoStartEnabled
    )
}

private fun formatDiagnosticEntries(entries: List<DiagnosticLogEntry>): String =
    entries.joinToString(separator = "\n") { entry ->
        "[${entry.timestamp}] [${entry.level.name}] ${entry.message}"
    }
