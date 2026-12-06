package com.mastersoft.velocast.host.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val FIRST_RUN_CARD_COUNT = 3

/** Immutable UI state for the First run screen (`S14`). */
@Immutable
data class FirstRunUiState(val currentPage: Int = 0, val totalPages: Int = FIRST_RUN_CARD_COUNT) {
    val isLastPage: Boolean
        get() = currentPage >= totalPages - 1
}

/** One-shot navigation events emitted by [FirstRunViewModel]. */
sealed interface FirstRunEvent {
    data object NavigateToPrepare : FirstRunEvent
}

/** Coordinates the 3-card skippable First run introduction and completion persistence. */
class FirstRunViewModel(private val prefsGateway: HostPrefsGateway) : ViewModel() {
    private val mutableState = MutableStateFlow(FirstRunUiState())
    val uiState: StateFlow<FirstRunUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<FirstRunEvent>(Channel.BUFFERED)
    val events: Flow<FirstRunEvent> = eventChannel.receiveAsFlow()

    fun selectPage(page: Int) {
        val clamped = page.coerceIn(0, FIRST_RUN_CARD_COUNT - 1)
        mutableState.update { it.copy(currentPage = clamped) }
    }

    fun next() {
        val state = mutableState.value
        if (state.isLastPage) {
            completeAndStart()
        } else {
            mutableState.update { it.copy(currentPage = it.currentPage + 1) }
        }
    }

    fun skip() {
        completeAndStart()
    }

    fun start() {
        completeAndStart()
    }

    private fun completeAndStart() {
        prefsGateway.markFirstRunCompleted()
        viewModelScope.launch {
            eventChannel.send(FirstRunEvent.NavigateToPrepare)
        }
    }
}
