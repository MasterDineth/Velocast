package com.mastersoft.velocast.host.ui

import android.content.Intent
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.GuideTarget
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistEvent
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrepareChecklistViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `fixNextItem automatically fixes global setting when WRITE_SECURE_SETTINGS is granted`() =
        runTest {
            val statusGateway = FakeHostStatusGateway()
            statusGateway.reader.configureAllReady()
            statusGateway.reader.globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
                SettingReadResult.Found(604_800_000L)

            val vm = PrepareChecklistViewModel(statusGateway)
            assertFalse(vm.uiState.value.allRequiredDone)
            assertEquals(9, vm.uiState.value.requiredDoneCount)
            assertEquals(10, vm.uiState.value.requiredTotalCount)
            assertEquals(ChecklistItemId.NO_AUTH_TIMEOUT, vm.uiState.value.nextActionableId)

            vm.fixNextItem()

            assertTrue(vm.uiState.value.allRequiredDone)
            assertEquals(10, vm.uiState.value.requiredDoneCount)
            assertEquals(R.string.prepare_fix_applied, vm.uiState.value.feedbackRes)
        }

    @Test
    fun `fixItem opens pairing helper for secure settings and advanced for optional launcher`() =
        runTest {
            val statusGateway = FakeHostStatusGateway()
            statusGateway.reader.configureAllReady()
            statusGateway.reader.writeSecureSettingsGranted = false
            statusGateway.reader.optionalLauncher =
                com.mastersoft.velocast.host.checklist.OptionalLauncherAvailability.NONE

            val vm = PrepareChecklistViewModel(statusGateway)

            vm.fixItem(ChecklistItemId.SECURE_SETTINGS_GRANTED)
            assertEquals(PrepareChecklistEvent.NavigateToPairingHelper, vm.events.first())

            vm.fixItem(ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE)
            assertEquals(PrepareChecklistEvent.NavigateToAdvanced, vm.events.first())
        }

    @Test
    fun `fixNextItem emits LaunchSettingsIntent when item requires system settings`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        statusGateway.reader.configureAllReady()
        statusGateway.reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] =
            SettingReadResult.Found(0)
        statusGateway.reader.writeSecureSettingsGranted = false
        val devIntent = Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
        statusGateway.setGuideIntent(GuideTarget.WIRELESS_DEBUGGING, devIntent)

        val vm = PrepareChecklistViewModel(statusGateway)
        val wifiRow = vm.uiState.value.items.first { it.id == ChecklistItemId.WIRELESS_DEBUGGING }
        assertEquals(ChecklistStatus.NeedsAction, wifiRow.status)

        vm.fixNextItem()

        val event = vm.events.first()
        assertTrue(event is PrepareChecklistEvent.LaunchSettingsIntent)
        assertEquals(devIntent, (event as PrepareChecklistEvent.LaunchSettingsIntent).intent)
    }

    @Test
    fun `fixNextItem navigates to Status when all required items are done`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        statusGateway.reader.configureAllReady()

        val vm = PrepareChecklistViewModel(statusGateway)
        assertTrue(vm.uiState.value.allRequiredDone)

        vm.fixNextItem()

        assertEquals(PrepareChecklistEvent.NavigateToStatus, vm.events.first())
    }
}
