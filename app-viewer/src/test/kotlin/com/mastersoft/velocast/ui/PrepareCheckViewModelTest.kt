package com.mastersoft.velocast.ui

import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.PrepareReport
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.launcher.adb.PrepareStepStatus
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckEvent
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PrepareCheckViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun mapsPartialPrepareResultsAndSurfacesOldScreenGuidance() = runTest {
        val store = InMemoryDeviceStore()
        store.upsert(sampleDevice(id = "dev-1", preparedItems = emptySet()))
        val gateway = FakeViewerPrepareGateway()
        gateway.runner = { _, onStep ->
            val results = listOf(
                PrepareStepResult(
                    PrepareStepId.STAY_ON_WHILE_PLUGGED_IN,
                    PrepareStepStatus.Done
                ),
                PrepareStepResult(
                    PrepareStepId.DISABLE_ADB_AUTH_TIMEOUT,
                    PrepareStepStatus.AlreadyDone
                ),
                PrepareStepResult(
                    PrepareStepId.GRANT_WRITE_SECURE_SETTINGS,
                    PrepareStepStatus.NeedsUser("Allow USB debugging (Security settings)")
                ),
                PrepareStepResult(
                    PrepareStepId.BATTERY_WHITELIST,
                    PrepareStepStatus.NeedsUser("Install Host app first")
                ),
                PrepareStepResult(
                    PrepareStepId.ALLOW_RUN_ANY_IN_BACKGROUND,
                    PrepareStepStatus.Failed("Denied by ROM")
                )
            )
            results.forEach(onStep)
            PrepareReport(results)
        }

        val vm = PrepareCheckViewModel(
            deviceId = "dev-1",
            deviceStore = store,
            prepareGateway = gateway,
            autoRun = true
        )

        val state = vm.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.hasUnresolvedItems)
        assertEquals(3, state.itemsNeedingOldScreen.size)
        assertEquals(
            ChecklistStatus.Done,
            state.items.first { it.id == PrepareStepId.STAY_ON_WHILE_PLUGGED_IN }.status
        )
        assertEquals(
            ChecklistStatus.NeedsAction,
            state.items.first { it.id == PrepareStepId.GRANT_WRITE_SECURE_SETTINGS }.status
        )

        vm.onOpenHostInstructions()
        assertTrue(vm.uiState.value.showHostInstructionsDialog)
        vm.onDismissHostInstructions()
        assertFalse(vm.uiState.value.showHostInstructionsDialog)

        vm.onContinue()
        assertEquals(PrepareCheckEvent.NavigateToDeviceDetails("dev-1"), vm.events.first())
    }

    @Test
    fun mapsAdbFailureDuringPrepareToErrorPanel() = runTest {
        val store = InMemoryDeviceStore()
        store.upsert(sampleDevice(id = "dev-1"))
        val gateway = FakeViewerPrepareGateway()
        gateway.runner = { _, _ ->
            throw AdbClientException(AdbFailure.DebuggingOff("USB debugging off"))
        }

        val vm = PrepareCheckViewModel(
            deviceId = "dev-1",
            deviceStore = store,
            prepareGateway = gateway,
            autoRun = true
        )

        assertEquals(
            R.string.error_cause_debugging_off,
            vm.uiState.value.error?.causeMessageRes
        )
    }
}
