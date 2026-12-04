package com.mastersoft.velocast.ui.viewmodel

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

private const val ONBOARDING_TOTAL_PAGES = 3

/** Immutable UI state for the 3-card onboarding walkthrough. */
@Immutable
data class OnboardingUiState(
    val currentPage: Int = 0,
    val totalPages: Int = ONBOARDING_TOTAL_PAGES,
    val notificationPermissionRequested: Boolean = false
) {
    val isLastPage: Boolean
        get() = currentPage >= totalPages - 1
}

/** One-shot navigation events emitted by [OnboardingViewModel]. */
sealed interface OnboardingEvent {
    data object NavigateToDevices : OnboardingEvent
}

/** ViewModel driving the skippable 3-card onboarding flow (`S13A`). */
class OnboardingViewModel(private val gateway: OnboardingGateway) : ViewModel() {
    private val mutableState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<OnboardingEvent>(Channel.BUFFERED)
    val events: Flow<OnboardingEvent> = eventChannel.receiveAsFlow()

    fun onPageChanged(page: Int) {
        val clamped = page.coerceIn(0, ONBOARDING_TOTAL_PAGES - 1)
        mutableState.update { it.copy(currentPage = clamped) }
    }

    fun onNext() {
        val state = mutableState.value
        if (state.isLastPage) {
            completeOnboarding()
        } else {
            mutableState.update { it.copy(currentPage = state.currentPage + 1) }
        }
    }

    fun onSkip() {
        completeOnboarding()
    }

    fun onGetStarted() {
        completeOnboarding()
    }

    fun onRequestNotifications() {
        gateway.requestNotificationPermission()
        mutableState.update { it.copy(notificationPermissionRequested = true) }
    }

    private fun completeOnboarding() {
        gateway.markOnboardingCompleted()
        viewModelScope.launch {
            eventChannel.send(OnboardingEvent.NavigateToDevices)
        }
    }
}
