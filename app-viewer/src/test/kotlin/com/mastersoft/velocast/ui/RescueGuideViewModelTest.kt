package com.mastersoft.velocast.ui

import com.mastersoft.velocast.ui.viewmodel.RescueFlowNode
import com.mastersoft.velocast.ui.viewmodel.RescueGuideViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueGuideViewModelTest {
    @Test
    fun `decision flow reaches all outcomes and supports back and reset`() {
        val vm = RescueGuideViewModel()
        assertEquals(RescueFlowNode.ScreenVisible, vm.uiState.value.currentNode)
        assertFalse(vm.uiState.value.canGoBack)

        // Screen visible -> touch broken -> debugging off -> OTG mouse
        vm.answerYes()
        assertEquals(RescueFlowNode.TouchWorks, vm.uiState.value.currentNode)
        vm.answerNo()
        assertEquals(RescueFlowNode.DebuggingEnabled, vm.uiState.value.currentNode)
        vm.answerNo()
        assertEquals(RescueFlowNode.OutcomeOtgMouse, vm.uiState.value.currentNode)
        assertTrue(vm.uiState.value.highlightOtgWalkthrough)
        assertTrue(vm.uiState.value.canGoBack)

        // Back to DebuggingEnabled -> Yes -> Connect USB
        vm.stepBack()
        assertEquals(RescueFlowNode.DebuggingEnabled, vm.uiState.value.currentNode)
        vm.answerYes()
        assertEquals(RescueFlowNode.OutcomeConnectUsb, vm.uiState.value.currentNode)

        // Reset -> Screen black -> Not prepared -> Honest limits
        vm.reset()
        assertEquals(RescueFlowNode.ScreenVisible, vm.uiState.value.currentNode)
        vm.answerNo()
        assertEquals(RescueFlowNode.AlreadyPrepared, vm.uiState.value.currentNode)
        vm.answerNo()
        assertEquals(RescueFlowNode.OutcomeHonestLimits, vm.uiState.value.currentNode)
        assertTrue(vm.uiState.value.highlightHonestLimits)
    }
}
