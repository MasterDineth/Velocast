package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.ui.viewmodel.FirstRunEvent
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FirstRunViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `next advances across 3 cards and start marks first run complete`() = runTest {
        val prefs = FakeHostPrefsGateway()
        val vm = FirstRunViewModel(prefs)

        assertEquals(0, vm.uiState.value.currentPage)
        assertFalse(vm.uiState.value.isLastPage)

        vm.next()
        assertEquals(1, vm.uiState.value.currentPage)

        vm.next()
        assertEquals(2, vm.uiState.value.currentPage)
        assertTrue(vm.uiState.value.isLastPage)

        vm.start()
        assertTrue(prefs.firstRunCompleted)
        assertEquals(1, prefs.markCompletedCalls)
        assertEquals(FirstRunEvent.NavigateToPrepare, vm.events.first())
    }

    @Test
    fun `skip marks first run complete and navigates to prepare`() = runTest {
        val prefs = FakeHostPrefsGateway()
        val vm = FirstRunViewModel(prefs)

        vm.skip()

        assertTrue(prefs.firstRunCompleted)
        assertEquals(FirstRunEvent.NavigateToPrepare, vm.events.first())
    }
}
