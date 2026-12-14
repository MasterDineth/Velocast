package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItem
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.ServerProcessState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Single regressed or incomplete required item displayed in the Status Needs-attention card. */
@Immutable
data class StatusAttentionItemUi(
    val id: ChecklistItemId,
    @StringRes val titleRes: Int,
    @StringRes val reasonRes: Int
)

/** Immutable UI state for the Status home screen (`S14`). */
@Immutable
data class StatusHomeUiState(
    val readiness: HostReadiness = HostReadiness.UNKNOWN,
    val isStreaming: Boolean = false,
    val attentionItems: List<StatusAttentionItemUi> = emptyList(),
    val hasPairedViewer: Boolean = false,
    val pairedViewerName: String? = null,
    val pairedAtEpochMs: Long? = null,
    val address: String? = null,
    val port: Int = 0,
    @StringRes val methodLabelRes: Int = R.string.status_method_standard,
    val lastSessionEpochMs: Long? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val startAfterRebootEnabled: Boolean = false,
    val keepAwakeWhileChargingEnabled: Boolean = false,
    val isRefreshing: Boolean = false
)

/** One-shot events emitted by [StatusHomeViewModel]. */
sealed interface StatusHomeEvent {
    data class CopyAddress(val address: String) : StatusHomeEvent
    data class LaunchSettingsIntent(val intent: Intent) : StatusHomeEvent
    data class NavigateToPrepare(val focusItemId: String? = null) : StatusHomeEvent
    data object NavigateToAdvanced : StatusHomeEvent
    data class ShowFeedback(@StringRes val messageRes: Int? = null, val text: String? = null) :
        StatusHomeEvent
}

/**
 * ViewModel for Status home exposing immutable rescue-readiness, endpoint, battery, and standby
 * toggles derived from [HostStatus].
 */
class StatusHomeViewModel(
    private val statusGateway: HostStatusGateway,
    autoRefresh: Boolean = true
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        mapStatusUi(
            status = statusGateway.status.value,
            items = statusGateway.checklistItems,
            isRefreshing = false
        )
    )
    val uiState: StateFlow<StatusHomeUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<StatusHomeEvent>(Channel.BUFFERED)
    val events: Flow<StatusHomeEvent> = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            statusGateway.status.collectLatest { status ->
                mutableState.update { current ->
                    mapStatusUi(
                        status = status,
                        items = statusGateway.checklistItems,
                        isRefreshing = current.isRefreshing
                    )
                }
            }
        }
        if (autoRefresh) {
            refresh()
        }
    }

    fun refresh() {
        mutableState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            statusGateway.refresh()
            mutableState.update { it.copy(isRefreshing = false) }
        }
    }

    fun copyAddress() {
        val address = mutableState.value.address ?: return
        viewModelScope.launch {
            eventChannel.send(StatusHomeEvent.CopyAddress(address))
            eventChannel.send(
                StatusHomeEvent.ShowFeedback(messageRes = R.string.status_address_copied)
            )
        }
    }

    fun fixAttentionItem(id: ChecklistItemId) {
        viewModelScope.launch {
            if (id == ChecklistItemId.SECURE_SETTINGS_GRANTED) {
                eventChannel.send(StatusHomeEvent.NavigateToPrepare(id.storageKey))
                return@launch
            }
            when (val result = statusGateway.fixItem(id)) {
                FixResult.Fixed ->
                    eventChannel.send(
                        StatusHomeEvent.ShowFeedback(messageRes = R.string.prepare_fix_applied)
                    )

                is FixResult.NeedsUserAction -> {
                    val intent = result.guideIntent ?: statusGateway.guideFor(id)
                    if (intent != null) {
                        eventChannel.send(StatusHomeEvent.LaunchSettingsIntent(intent))
                    } else {
                        eventChannel.send(StatusHomeEvent.NavigateToPrepare(id.storageKey))
                    }
                }

                is FixResult.Failed ->
                    eventChannel.send(StatusHomeEvent.ShowFeedback(text = result.reason))
            }
        }
    }

    fun toggleStartAfterReboot(enabled: Boolean) {
        viewModelScope.launch {
            handleToggleResult(
                result = statusGateway.setStartAfterReboot(enabled),
                successMessageRes = R.string.status_reboot_updated
            )
        }
    }

    fun toggleKeepAwakeWhileCharging(enabled: Boolean) {
        viewModelScope.launch {
            handleToggleResult(
                result = statusGateway.setStayAwakeWhileCharging(enabled),
                successMessageRes = R.string.prepare_fix_applied
            )
        }
    }

    fun openPrepare(focusItemId: String? = null) {
        viewModelScope.launch {
            eventChannel.send(StatusHomeEvent.NavigateToPrepare(focusItemId))
        }
    }

    fun openAdvanced() {
        viewModelScope.launch {
            eventChannel.send(StatusHomeEvent.NavigateToAdvanced)
        }
    }

    private suspend fun handleToggleResult(result: FixResult, @StringRes successMessageRes: Int) {
        when (result) {
            FixResult.Fixed ->
                eventChannel.send(StatusHomeEvent.ShowFeedback(messageRes = successMessageRes))

            is FixResult.NeedsUserAction -> {
                val intent = result.guideIntent
                if (intent != null) {
                    eventChannel.send(StatusHomeEvent.LaunchSettingsIntent(intent))
                } else {
                    eventChannel.send(StatusHomeEvent.ShowFeedback(text = result.reason))
                }
            }

            is FixResult.Failed ->
                eventChannel.send(StatusHomeEvent.ShowFeedback(text = result.reason))
        }
    }
}

private fun mapStatusUi(
    status: HostStatus,
    items: List<ChecklistItem>,
    isRefreshing: Boolean
): StatusHomeUiState {
    val itemsById = items.associateBy { it.id }
    val regressedOrIncomplete = buildAttentionList(status, items, itemsById)
    val streaming = (status.serverState as? ServerProcessState.Running)?.activeSession == true
    val rebootDone = status.checklistStates[ChecklistItemId.BOOT_RECEIVER_READY] == ItemState.Done
    val stayAwakeDone =
        status.checklistStates[ChecklistItemId.STAY_AWAKE_WHILE_CHARGING] == ItemState.Done
    return StatusHomeUiState(
        readiness = status.readiness,
        isStreaming = streaming,
        attentionItems = regressedOrIncomplete,
        hasPairedViewer = status.hasPairedViewer,
        pairedViewerName = status.pairedViewerName,
        pairedAtEpochMs = status.pairedAtEpochMs,
        address = status.address,
        port = status.port,
        methodLabelRes = plainMethodLabelRes(status.method),
        lastSessionEpochMs = status.lastSessionEpochMs,
        batteryPercent = status.batteryPercent,
        isCharging = status.isCharging,
        startAfterRebootEnabled = rebootDone,
        keepAwakeWhileChargingEnabled = stayAwakeDone,
        isRefreshing = isRefreshing
    )
}

private fun buildAttentionList(
    status: HostStatus,
    items: List<ChecklistItem>,
    itemsById: Map<ChecklistItemId, ChecklistItem>
): List<StatusAttentionItemUi> {
    val regressed = ChecklistItemId.entries
        .filter { it in status.regressedItems }
        .mapNotNull { id ->
            itemsById[id]?.let {
                StatusAttentionItemUi(id = id, titleRes = it.titleRes, reasonRes = it.reasonRes)
            }
        }
    if (regressed.isNotEmpty()) return regressed
    return items
        .filter { item ->
            item.isRequired && status.checklistStates[item.id] == ItemState.NeedsAction
        }
        .map { item ->
            StatusAttentionItemUi(
                id = item.id,
                titleRes = item.titleRes,
                reasonRes = item.reasonRes
            )
        }
}

@StringRes
private fun plainMethodLabelRes(method: HostLaunchMethod): Int = when (method) {
    HostLaunchMethod.SHIZUKU -> R.string.status_method_background

    HostLaunchMethod.ROOT -> R.string.status_method_elevated

    HostLaunchMethod.ADB_WIFI,
    HostLaunchMethod.ADB_USB,
    HostLaunchMethod.NONE -> R.string.status_method_standard
}
