package com.mastersoft.velocast.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.launcher.adb.PrepareStepStatus
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val WIZARD_TOTAL_STEPS = 3

/** Immutable UI row representing a single [PrepareStepId] inside `ChecklistRow`. */
@Immutable
data class PrepareChecklistItemUi(
    val id: PrepareStepId,
    @StringRes val titleRes: Int,
    @StringRes val reasonRes: Int,
    val status: ChecklistStatus,
    @StringRes val fixInstructionsRes: Int,
    val needsOldScreen: Boolean,
    val detail: String? = null
)

/** Immutable UI state for the Prepare Check screen (`S13A`). */
@Immutable
data class PrepareCheckUiState(
    val deviceId: String,
    val deviceName: String = "",
    val currentStep: Int = WIZARD_TOTAL_STEPS,
    val totalSteps: Int = WIZARD_TOTAL_STEPS,
    val isRunning: Boolean = false,
    val items: List<PrepareChecklistItemUi> = defaultPrepareItems(),
    val showHostInstructionsDialog: Boolean = false,
    val error: ViewerErrorUiModel? = null
) {
    val hasUnresolvedItems: Boolean
        get() = items.any { it.status != ChecklistStatus.Done }

    val itemsNeedingOldScreen: List<PrepareChecklistItemUi>
        get() = items.filter { it.status != ChecklistStatus.Done && it.needsOldScreen }
}

/** One-shot navigation events emitted by [PrepareCheckViewModel]. */
sealed interface PrepareCheckEvent {
    data class NavigateToDeviceDetails(val deviceId: String) : PrepareCheckEvent
    data object NavigateToRescueGuide : PrepareCheckEvent
    data object ShowDiagnosticsCopied : PrepareCheckEvent
}

/** ViewModel running [PrepareRunner] checks and mapping live results into [ChecklistRow] items. */
class PrepareCheckViewModel(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val prepareGateway: ViewerPrepareGateway,
    autoRun: Boolean = true,
    private val copyDiagnostics: () -> Unit = {}
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        PrepareCheckUiState(
            deviceId = deviceId,
            deviceName = deviceStore.get(deviceId)?.displayName.orEmpty(),
            items = buildItemsFromSaved(deviceStore.get(deviceId)?.preparedItems.orEmpty())
        )
    )
    val uiState: StateFlow<PrepareCheckUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<PrepareCheckEvent>(Channel.BUFFERED)
    val events: Flow<PrepareCheckEvent> = eventChannel.receiveAsFlow()

    private var runJob: Job? = null

    init {
        if (autoRun) {
            runChecks()
        }
    }

    fun runChecks() {
        runJob?.cancel()
        mutableState.update {
            it.copy(
                deviceName = deviceStore.get(deviceId)?.displayName.orEmpty(),
                isRunning = true,
                error = null
            )
        }
        runJob = viewModelScope.launch {
            runCatching {
                prepareGateway.runPrepareChecks(deviceId) { stepResult ->
                    applyStepResult(stepResult)
                }
            }.onSuccess {
                mutableState.update { it.copy(isRunning = false) }
            }.onFailure { throwable ->
                if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                val failure = when (throwable) {
                    is AdbClientException -> throwable.failure
                    is IOException -> AdbFailure.TransportError(throwable.message)
                    else -> AdbFailure.TransportError(throwable.message)
                }
                mutableState.update {
                    it.copy(isRunning = false, error = ViewerErrorMapper.map(failure))
                }
            }
        }
    }

    fun onOpenHostInstructions() {
        mutableState.update { it.copy(showHostInstructionsDialog = true) }
    }

    fun onDismissHostInstructions() {
        mutableState.update { it.copy(showHostInstructionsDialog = false) }
    }

    fun onContinue() {
        viewModelScope.launch {
            eventChannel.send(PrepareCheckEvent.NavigateToDeviceDetails(deviceId))
        }
    }

    fun onOpenRescueGuide() {
        viewModelScope.launch { eventChannel.send(PrepareCheckEvent.NavigateToRescueGuide) }
    }

    fun onCopyDiagnostics() {
        copyDiagnostics()
        viewModelScope.launch { eventChannel.send(PrepareCheckEvent.ShowDiagnosticsCopied) }
    }

    private fun applyStepResult(stepResult: PrepareStepResult) {
        val mapped = mapStepResult(stepResult)
        mutableState.update { state ->
            state.copy(
                items = state.items.map { existing ->
                    if (existing.id == mapped.id) mapped else existing
                }
            )
        }
    }
}

private data class StepCopySpec(
    @StringRes val titleRes: Int,
    @StringRes val doneReasonRes: Int,
    @StringRes val needsReasonRes: Int,
    @StringRes val fixInstructionsRes: Int,
    val needsOldScreen: Boolean
)

private fun specFor(id: PrepareStepId): StepCopySpec = when (id) {
    PrepareStepId.STAY_ON_WHILE_PLUGGED_IN -> StepCopySpec(
        titleRes = R.string.prepare_step_stay_awake_title,
        doneReasonRes = R.string.prepare_step_stay_awake_done,
        needsReasonRes = R.string.prepare_step_stay_awake_needs,
        fixInstructionsRes = R.string.prepare_step_stay_awake_fix,
        needsOldScreen = true
    )

    PrepareStepId.DISABLE_ADB_AUTH_TIMEOUT -> StepCopySpec(
        titleRes = R.string.prepare_step_auth_timeout_title,
        doneReasonRes = R.string.prepare_step_auth_timeout_done,
        needsReasonRes = R.string.prepare_step_auth_timeout_needs,
        fixInstructionsRes = R.string.prepare_step_auth_timeout_fix,
        needsOldScreen = true
    )

    PrepareStepId.GRANT_WRITE_SECURE_SETTINGS -> StepCopySpec(
        titleRes = R.string.prepare_step_secure_settings_title,
        doneReasonRes = R.string.prepare_step_secure_settings_done,
        needsReasonRes = R.string.prepare_step_secure_settings_needs,
        fixInstructionsRes = R.string.prepare_step_secure_settings_fix,
        needsOldScreen = true
    )

    PrepareStepId.BATTERY_WHITELIST -> StepCopySpec(
        titleRes = R.string.prepare_step_battery_title,
        doneReasonRes = R.string.prepare_step_battery_done,
        needsReasonRes = R.string.prepare_step_battery_needs,
        fixInstructionsRes = R.string.prepare_step_battery_fix,
        needsOldScreen = true
    )

    PrepareStepId.ALLOW_RUN_ANY_IN_BACKGROUND -> StepCopySpec(
        titleRes = R.string.prepare_step_background_title,
        doneReasonRes = R.string.prepare_step_background_done,
        needsReasonRes = R.string.prepare_step_background_needs,
        fixInstructionsRes = R.string.prepare_step_background_fix,
        needsOldScreen = true
    )
}

internal fun defaultPrepareItems(): List<PrepareChecklistItemUi> = buildItemsFromSaved(emptySet())

internal fun buildItemsFromSaved(preparedKeys: Set<String>): List<PrepareChecklistItemUi> =
    PrepareStepId.entries.map { id ->
        val spec = specFor(id)
        val isDone = id.storageKey in preparedKeys
        PrepareChecklistItemUi(
            id = id,
            titleRes = spec.titleRes,
            reasonRes = if (isDone) spec.doneReasonRes else spec.needsReasonRes,
            status = if (isDone) ChecklistStatus.Done else ChecklistStatus.Optional,
            fixInstructionsRes = spec.fixInstructionsRes,
            needsOldScreen = spec.needsOldScreen
        )
    }

internal fun mapStepResult(result: PrepareStepResult): PrepareChecklistItemUi {
    val spec = specFor(result.id)
    return when (val status = result.status) {
        PrepareStepStatus.Done, PrepareStepStatus.AlreadyDone -> PrepareChecklistItemUi(
            id = result.id,
            titleRes = spec.titleRes,
            reasonRes = spec.doneReasonRes,
            status = ChecklistStatus.Done,
            fixInstructionsRes = spec.fixInstructionsRes,
            needsOldScreen = false
        )

        is PrepareStepStatus.NeedsUser -> PrepareChecklistItemUi(
            id = result.id,
            titleRes = spec.titleRes,
            reasonRes = spec.needsReasonRes,
            status = ChecklistStatus.NeedsAction,
            fixInstructionsRes = spec.fixInstructionsRes,
            needsOldScreen = true,
            detail = status.reason
        )

        is PrepareStepStatus.Failed -> PrepareChecklistItemUi(
            id = result.id,
            titleRes = spec.titleRes,
            reasonRes = spec.needsReasonRes,
            status = ChecklistStatus.NeedsAction,
            fixInstructionsRes = spec.fixInstructionsRes,
            needsOldScreen = spec.needsOldScreen,
            detail = status.reason
        )
    }
}
