package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItem
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.status.HostStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable row model rendered by `ChecklistRow` on the Prepare checklist hub. */
@Immutable
data class PrepareChecklistItemUi(
    val id: ChecklistItemId,
    @StringRes val titleRes: Int,
    @StringRes val reasonRes: Int,
    @StringRes val fixInstructionsRes: Int,
    val status: ChecklistStatus,
    @StringRes val actionLabelRes: Int?,
    val isRequired: Boolean,
    val isFocused: Boolean
)

/** Immutable UI state for the Prepare checklist hub (`S14`). */
@Immutable
data class PrepareChecklistUiState(
    val requiredDoneCount: Int = 0,
    val requiredTotalCount: Int = 0,
    val progressFraction: Float = 0f,
    val items: List<PrepareChecklistItemUi> = emptyList(),
    val nextActionableId: ChecklistItemId? = null,
    val allRequiredDone: Boolean = false,
    val isRefreshing: Boolean = false,
    val focusedItemId: ChecklistItemId? = null,
    @StringRes val feedbackRes: Int? = null,
    val feedbackText: String? = null
)

/** One-shot side effects emitted by [PrepareChecklistViewModel]. */
sealed interface PrepareChecklistEvent {
    data class LaunchSettingsIntent(val intent: Intent) : PrepareChecklistEvent
    data object NavigateToPairingHelper : PrepareChecklistEvent
    data object NavigateToAdvanced : PrepareChecklistEvent
    data object NavigateToStatus : PrepareChecklistEvent
}

/**
 * ViewModel for the Prepare checklist hub, mapping [HostStatus] and [ChecklistItem]s into
 * immutable UI state with one-tap fix actions.
 */
class PrepareChecklistViewModel(
    private val statusGateway: HostStatusGateway,
    focusItemStorageKey: String? = null,
    autoRefresh: Boolean = true
) : ViewModel() {
    private val initialFocusId = ChecklistItemId.entries.firstOrNull {
        it.storageKey == focusItemStorageKey
    }
    private val mutableState = MutableStateFlow(
        mapToUiState(
            status = statusGateway.status.value,
            items = statusGateway.checklistItems,
            focusedId = initialFocusId,
            isRefreshing = false
        )
    )
    val uiState: StateFlow<PrepareChecklistUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<PrepareChecklistEvent>(Channel.BUFFERED)
    val events: Flow<PrepareChecklistEvent> = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            statusGateway.status.collectLatest { status ->
                mutableState.update { current ->
                    mapToUiState(
                        status = status,
                        items = statusGateway.checklistItems,
                        focusedId = current.focusedItemId,
                        isRefreshing = current.isRefreshing,
                        feedbackRes = current.feedbackRes,
                        feedbackText = current.feedbackText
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

    fun fixNextItem() {
        val nextId = mutableState.value.nextActionableId
        if (nextId == null) {
            viewModelScope.launch { eventChannel.send(PrepareChecklistEvent.NavigateToStatus) }
        } else {
            fixItem(nextId)
        }
    }

    fun fixItem(id: ChecklistItemId) {
        mutableState.update { it.copy(focusedItemId = id, feedbackRes = null, feedbackText = null) }
        viewModelScope.launch {
            handleDirectOrEngineFix(id)
        }
    }

    fun openPairingHelper() {
        viewModelScope.launch { eventChannel.send(PrepareChecklistEvent.NavigateToPairingHelper) }
    }

    fun openStatus() {
        viewModelScope.launch { eventChannel.send(PrepareChecklistEvent.NavigateToStatus) }
    }

    fun dismissFeedback() {
        mutableState.update { it.copy(feedbackRes = null, feedbackText = null) }
    }

    private suspend fun handleDirectOrEngineFix(id: ChecklistItemId) {
        val currentStatus = statusGateway.status.value.checklistStates[id]
        when {
            id == ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE && currentStatus != ItemState.Done ->
                eventChannel.send(PrepareChecklistEvent.NavigateToAdvanced)

            id == ChecklistItemId.SECURE_SETTINGS_GRANTED && currentStatus != ItemState.Done ->
                eventChannel.send(PrepareChecklistEvent.NavigateToPairingHelper)

            else -> when (val result = statusGateway.fixItem(id)) {
                FixResult.Fixed ->
                    mutableState.update { it.copy(feedbackRes = R.string.prepare_fix_applied) }

                is FixResult.NeedsUserAction -> {
                    val intent = result.guideIntent ?: statusGateway.guideFor(id)
                    if (intent != null) {
                        eventChannel.send(PrepareChecklistEvent.LaunchSettingsIntent(intent))
                    } else if (id == ChecklistItemId.CHARGING_STATE) {
                        mutableState.update {
                            it.copy(feedbackRes = R.string.prepare_fix_charging)
                        }
                    } else {
                        mutableState.update { it.copy(feedbackText = result.reason) }
                    }
                }

                is FixResult.Failed ->
                    mutableState.update { it.copy(feedbackText = result.reason) }
            }
        }
    }

    private fun mapToUiState(
        status: HostStatus,
        items: List<ChecklistItem>,
        focusedId: ChecklistItemId?,
        isRefreshing: Boolean,
        @StringRes feedbackRes: Int? = null,
        feedbackText: String? = null
    ): PrepareChecklistUiState {
        val requiredItems = items.filter { it.isRequired }
        val requiredDone = requiredItems.count { status.checklistStates[it.id] == ItemState.Done }
        val requiredTotal = requiredItems.size
        val fraction = if (requiredTotal == 0) 1f else requiredDone.toFloat() / requiredTotal
        val nextItem = statusGateway.nextActionableItem(status.checklistStates)
        val rows = items.map { item ->
            val state = status.checklistStates[item.id] ?: ItemState.Unknown
            val checklistStatus = mapItemStateToChecklistStatus(item.isRequired, state)
            PrepareChecklistItemUi(
                id = item.id,
                titleRes = item.titleRes,
                reasonRes = item.reasonRes,
                fixInstructionsRes = fixInstructionsFor(item.id),
                status = checklistStatus,
                actionLabelRes = actionLabelFor(item.id, checklistStatus),
                isRequired = item.isRequired,
                isFocused = item.id == focusedId
            )
        }
        return PrepareChecklistUiState(
            requiredDoneCount = requiredDone,
            requiredTotalCount = requiredTotal,
            progressFraction = fraction,
            items = rows,
            nextActionableId = nextItem?.id,
            allRequiredDone = requiredTotal > 0 && requiredDone == requiredTotal,
            isRefreshing = isRefreshing,
            focusedItemId = focusedId,
            feedbackRes = feedbackRes,
            feedbackText = feedbackText
        )
    }
}

private fun mapItemStateToChecklistStatus(isRequired: Boolean, state: ItemState): ChecklistStatus =
    when (state) {
        ItemState.Done -> ChecklistStatus.Done

        ItemState.Optional -> ChecklistStatus.Optional

        ItemState.NeedsAction, ItemState.Unknown ->
            if (isRequired) ChecklistStatus.NeedsAction else ChecklistStatus.Optional
    }

@StringRes
private fun actionLabelFor(id: ChecklistItemId, status: ChecklistStatus): Int? {
    if (status == ChecklistStatus.Done) return null
    return when (id) {
        ChecklistItemId.SECURE_SETTINGS_GRANTED -> R.string.prepare_item_action_pair

        ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE -> R.string.prepare_item_action_open_advanced

        ChecklistItemId.CHARGING_STATE -> null

        ChecklistItemId.NO_AUTH_TIMEOUT,
        ChecklistItemId.STAY_AWAKE_WHILE_CHARGING,
        ChecklistItemId.DEV_OPTIONS_ENABLED,
        ChecklistItemId.USB_DEBUGGING,
        ChecklistItemId.WIRELESS_DEBUGGING -> R.string.prepare_item_action_fix

        else -> R.string.prepare_item_action_open_settings
    }
}

@StringRes
private fun fixInstructionsFor(id: ChecklistItemId): Int = when (id) {
    ChecklistItemId.DEV_OPTIONS_ENABLED -> R.string.prepare_fix_dev_options
    ChecklistItemId.USB_DEBUGGING -> R.string.prepare_fix_usb_debugging
    ChecklistItemId.WIRELESS_DEBUGGING -> R.string.prepare_fix_wireless_debugging
    ChecklistItemId.NO_AUTH_TIMEOUT -> R.string.prepare_fix_no_auth_timeout
    ChecklistItemId.STAY_AWAKE_WHILE_CHARGING -> R.string.prepare_fix_stay_awake
    ChecklistItemId.BATTERY_OPTIMISATION_OFF -> R.string.prepare_fix_battery_opt
    ChecklistItemId.NOTIFICATIONS_ALLOWED -> R.string.prepare_fix_notifications
    ChecklistItemId.SECURE_SETTINGS_GRANTED -> R.string.prepare_fix_secure_settings
    ChecklistItemId.BOOT_RECEIVER_READY -> R.string.prepare_fix_boot_receiver
    ChecklistItemId.WIFI_CONNECTED -> R.string.prepare_fix_wifi
    ChecklistItemId.CHARGING_STATE -> R.string.prepare_fix_charging
    ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE -> R.string.prepare_fix_optional_launcher
}
