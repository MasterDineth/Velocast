package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.ItemState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val PAIRING_TOTAL_STEPS = 3
private const val STEP_OPEN_SETTINGS = 1
private const val STEP_SHARE_CODE = 2
private const val STEP_CONFIRMED = 3

/** Immutable UI state for the Pairing helper screen (`S14`). */
@Immutable
data class PairingHelperUiState(
    val currentStep: Int = STEP_OPEN_SETTINGS,
    val totalSteps: Int = PAIRING_TOTAL_STEPS,
    val isWindowOpen: Boolean = false,
    val isPaired: Boolean = false,
    val pairedViewerName: String? = null,
    val hasWifi: Boolean = true,
    val address: String? = null
)

/** One-shot events emitted by [PairingHelperViewModel]. */
sealed interface PairingHelperEvent {
    data class LaunchWirelessDebuggingIntent(val intent: Intent) : PairingHelperEvent
    data object SettingsUnavailable : PairingHelperEvent
    data object PairingCompleted : PairingHelperEvent
}

/**
 * Guides the user through Wireless debugging pairing, opens the pairing window, and advances
 * reactively when `PairingProvider` receives a valid secret from the viewer.
 */
class PairingHelperViewModel(
    private val pairingGateway: HostPairingGateway,
    private val statusGateway: HostStatusGateway,
    private val prefsGateway: HostPrefsGateway,
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {
    private val mutableState = MutableStateFlow(initialState())
    val uiState: StateFlow<PairingHelperUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<PairingHelperEvent>(Channel.BUFFERED)
    val events: Flow<PairingHelperEvent> = eventChannel.receiveAsFlow()

    init {
        pairingGateway.openPairingWindow()
        mutableState.update { it.copy(isWindowOpen = true) }

        viewModelScope.launch {
            statusGateway.status.collectLatest { status ->
                val wifiState = status.checklistStates[ChecklistItemId.WIFI_CONNECTED]
                mutableState.update {
                    it.copy(
                        hasWifi = wifiState != ItemState.NeedsAction,
                        address = status.address,
                        pairedViewerName = status.pairedViewerName ?: it.pairedViewerName
                    )
                }
            }
        }

        viewModelScope.launch {
            pairingGateway.pairingCompletedCount
                .drop(1)
                .collectLatest {
                    onPairingDetected()
                }
        }
    }

    fun openWirelessDebugging() {
        val intent = pairingGateway.wirelessDebuggingIntent()
        mutableState.update { current ->
            current.copy(currentStep = maxOf(current.currentStep, STEP_SHARE_CODE))
        }
        viewModelScope.launch {
            if (intent != null) {
                eventChannel.send(PairingHelperEvent.LaunchWirelessDebuggingIntent(intent))
            } else {
                eventChannel.send(PairingHelperEvent.SettingsUnavailable)
            }
        }
    }

    fun continueToPrepare() {
        viewModelScope.launch {
            eventChannel.send(PairingHelperEvent.PairingCompleted)
        }
    }

    override fun onCleared() {
        if (!mutableState.value.isPaired) {
            pairingGateway.closePairingWindow()
        }
        super.onCleared()
    }

    private fun initialState(): PairingHelperUiState {
        val alreadyPaired = pairingGateway.hasStoredPairingSecret()
        val status = statusGateway.status.value
        val wifiState = status.checklistStates[ChecklistItemId.WIFI_CONNECTED]
        return PairingHelperUiState(
            currentStep = if (alreadyPaired) STEP_CONFIRMED else STEP_OPEN_SETTINGS,
            isPaired = alreadyPaired,
            pairedViewerName = if (alreadyPaired) {
                prefsGateway.pairedViewerName ?: status.pairedViewerName
            } else {
                null
            },
            hasWifi = wifiState != ItemState.NeedsAction,
            address = status.address
        )
    }

    private suspend fun onPairingDetected() {
        prefsGateway.recordPairedNow(clock())
        val refreshed = statusGateway.refresh()
        val viewerName = prefsGateway.pairedViewerName ?: refreshed.pairedViewerName
        mutableState.update {
            it.copy(
                currentStep = STEP_CONFIRMED,
                isWindowOpen = false,
                isPaired = true,
                pairedViewerName = viewerName
            )
        }
        eventChannel.send(PairingHelperEvent.PairingCompleted)
    }
}
