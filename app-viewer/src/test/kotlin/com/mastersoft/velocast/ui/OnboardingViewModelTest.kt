package com.mastersoft.velocast.ui

import com.mastersoft.velocast.ui.viewmodel.OnboardingEvent
import com.mastersoft.velocast.ui.viewmodel.OnboardingViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnboardingViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun nextAdvancesPagesAndGetStartedCompletesOnboarding() = runTest {
        val gateway = FakeOnboardingGateway()
        val vm = OnboardingViewModel(gateway)

        assertEquals(0, vm.uiState.value.currentPage)
        vm.onNext()
        assertEquals(1, vm.uiState.value.currentPage)
        vm.onNext()
        assertEquals(2, vm.uiState.value.currentPage)
        assertTrue(vm.uiState.value.isLastPage)

        vm.onRequestNotifications()
        assertEquals(1, gateway.notificationRequestCalls)
        assertTrue(vm.uiState.value.notificationPermissionRequested)

        vm.onNext()
        assertEquals(1, gateway.completedCalls)
        assertEquals(OnboardingEvent.NavigateToDevices, vm.events.first())
    }

    @Test
    fun skipMarksCompletedAndEmitsNavigateToDevices() = runTest {
        val gateway = FakeOnboardingGateway()
        val vm = OnboardingViewModel(gateway)

        vm.onSkip()

        assertEquals(1, gateway.completedCalls)
        assertEquals(OnboardingEvent.NavigateToDevices, vm.events.first())
    }
}
