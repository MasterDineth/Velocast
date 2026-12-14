package com.mastersoft.velocast.host.status

import com.mastersoft.velocast.host.boot.BootStatus
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.launcher.root.RootLauncherMetadata
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.launcher.shizuku.nextAction
import com.mastersoft.velocast.protocol.ProtocolV2

/** Overall rescue-readiness classification for the old phone Host app. */
enum class HostReadiness {
    READY,
    NEEDS_ATTENTION,
    UNKNOWN
}

/**
 * Immutable Host status snapshot exposed as a `StateFlow` for UI and services, and persisted so
 * the Status screen renders immediately on launch.
 */
data class HostStatus(
    val readiness: HostReadiness = HostReadiness.UNKNOWN,
    val checklistStates: Map<ChecklistItemId, ItemState> = emptyMap(),
    val regressedItems: Set<ChecklistItemId> = emptySet(),
    val address: String? = null,
    val port: Int = ProtocolV2.DEFAULT_PORT,
    val method: HostLaunchMethod = HostLaunchMethod.ADB_WIFI,
    val serverState: ServerProcessState = ServerProcessState.Stopped,
    val shizukuState: ShizukuState = ShizukuState.NotInstalled,
    val shizukuNextAction: ShizukuNextAction = shizukuState.nextAction(),
    val isMdnsAdvertising: Boolean = false,
    val rootLauncherMetadata: RootLauncherMetadata = RootLauncherMetadata(),
    val rootSupervisorState: RootSupervisorState = RootSupervisorState.Idle,
    val isRootAutoStartEnabled: Boolean = false,
    val hasPairedViewer: Boolean = false,
    val pairedViewerName: String? = null,
    val pairedAtEpochMs: Long? = null,
    val lastSessionEpochMs: Long? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val bootStatus: BootStatus = BootStatus(),
    val updatedAtEpochMs: Long = 0L
)
