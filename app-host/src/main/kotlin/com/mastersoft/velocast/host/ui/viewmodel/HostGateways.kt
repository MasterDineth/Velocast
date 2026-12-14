package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Intent
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.host.checklist.ChecklistItem
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatus
import kotlinx.coroutines.flow.StateFlow

/** Narrow preferences gateway for [FirstRunViewModel] and [HostMainActivity]. */
interface HostPrefsGateway {
    val firstRunCompleted: Boolean
    val pairedAtEpochMs: Long?
    val pairedViewerName: String?
        get() = null
    fun markFirstRunCompleted()
    fun recordPairedNow(epochMs: Long)
    fun clearAll()
}

/** Narrow status & checklist gateway for [PrepareChecklistViewModel] and [StatusHomeViewModel]. */
interface HostStatusGateway {
    val status: StateFlow<HostStatus>
    val checklistItems: List<ChecklistItem>
    suspend fun refresh(): HostStatus
    suspend fun fixItem(id: ChecklistItemId): FixResult
    fun guideFor(id: ChecklistItemId): Intent?
    fun nextActionableItem(states: Map<ChecklistItemId, ItemState>): ChecklistItem?
    suspend fun setStayAwakeWhileCharging(enabled: Boolean): FixResult
    suspend fun setStartAfterReboot(enabled: Boolean): FixResult
}

/** Narrow pairing gateway for [PairingHelperViewModel]. */
interface HostPairingGateway {
    val pairingCompletedCount: StateFlow<Long>
    fun openPairingWindow()
    fun closePairingWindow()
    fun hasStoredPairingSecret(): Boolean
    fun wirelessDebuggingIntent(): Intent?
}

/** Narrow launcher control gateway for ADB, Shizuku, and Root in [AdvancedViewModel]. */
interface HostLauncherGateway {
    suspend fun selectLaunchMethod(method: HostLaunchMethod, port: Int)
    suspend fun performShizukuAction(port: Int): ShizukuActionOutcome
    suspend fun checkRootAccess(): Boolean
    suspend fun toggleRootServer(port: Int): Result<Unit>
    suspend fun setRootAutoStart(enabled: Boolean, port: Int): Result<Unit>
}

/** Narrow trust, redacted diagnostics, and reset gateway for [AdvancedViewModel]. */
interface HostTrustAndDiagnosticsGateway {
    fun hasPairedViewer(): Boolean
    fun deviceId(): String
    suspend fun revokePairedViewer(): Result<Unit>
    suspend fun readRedactedDiagnostics(includeRootLogs: Boolean): List<DiagnosticLogEntry>
    suspend fun clearLogs(): Result<Unit>
    suspend fun resetAll(): Result<Unit>
}

/** Result of executing the next contextual Shizuku button action in Advanced. */
sealed interface ShizukuActionOutcome {
    data object None : ShizukuActionOutcome
    data object PermissionRequested : ShizukuActionOutcome
    data object MissingPairingSecret : ShizukuActionOutcome
    data class OpenUrl(val url: String) : ShizukuActionOutcome
    data class LaunchIntent(val intent: Intent, val fallbackUrl: String) : ShizukuActionOutcome
    data class Failed(val message: String) : ShizukuActionOutcome
}
