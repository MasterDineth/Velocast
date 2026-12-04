package com.mastersoft.velocast.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Nodes of the Rescue guide decision flow (`docs/design-spec.md`, `docs/product-requirements.md`). */
enum class RescueFlowNode {
    ScreenVisible,
    TouchWorks,
    DebuggingEnabled,
    AlreadyPrepared,
    OutcomePrepareNow,
    OutcomeConnectUsb,
    OutcomeOtgMouse,
    OutcomeConnectPrepared,
    OutcomeHonestLimits
}

/** Immutable UI state for `RescueGuideScreen` (`S13B`). */
@Immutable
data class RescueGuideUiState(
    val currentNode: RescueFlowNode = RescueFlowNode.ScreenVisible,
    val history: List<RescueFlowNode> = emptyList()
) {
    val canGoBack: Boolean get() = history.isNotEmpty()
    val highlightOtgWalkthrough: Boolean get() = currentNode == RescueFlowNode.OutcomeOtgMouse
    val highlightHonestLimits: Boolean get() = currentNode == RescueFlowNode.OutcomeHonestLimits
}

/** ViewModel driving the interactive Rescue guide decision flow (`S13B`). */
class RescueGuideViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(RescueGuideUiState())
    val uiState: StateFlow<RescueGuideUiState> = mutableState.asStateFlow()

    fun answerYes() {
        val current = mutableState.value.currentNode
        val next = when (current) {
            RescueFlowNode.ScreenVisible -> RescueFlowNode.TouchWorks
            RescueFlowNode.TouchWorks -> RescueFlowNode.OutcomePrepareNow
            RescueFlowNode.DebuggingEnabled -> RescueFlowNode.OutcomeConnectUsb
            RescueFlowNode.AlreadyPrepared -> RescueFlowNode.OutcomeConnectPrepared
            else -> current
        }
        advanceTo(next)
    }

    fun answerNo() {
        val current = mutableState.value.currentNode
        val next = when (current) {
            RescueFlowNode.ScreenVisible -> RescueFlowNode.AlreadyPrepared
            RescueFlowNode.TouchWorks -> RescueFlowNode.DebuggingEnabled
            RescueFlowNode.DebuggingEnabled -> RescueFlowNode.OutcomeOtgMouse
            RescueFlowNode.AlreadyPrepared -> RescueFlowNode.OutcomeHonestLimits
            else -> current
        }
        advanceTo(next)
    }

    fun stepBack() {
        mutableState.update { state ->
            val prev = state.history.lastOrNull() ?: return@update state
            state.copy(
                currentNode = prev,
                history = state.history.dropLast(1)
            )
        }
    }

    fun reset() {
        mutableState.value = RescueGuideUiState()
    }

    private fun advanceTo(next: RescueFlowNode) {
        mutableState.update { state ->
            if (next == state.currentNode) {
                state
            } else {
                state.copy(currentNode = next, history = state.history + state.currentNode)
            }
        }
    }
}
