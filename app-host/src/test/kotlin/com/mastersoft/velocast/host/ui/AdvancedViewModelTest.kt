package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedDialog
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedEvent
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedLaunchChoice
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedViewModel
import com.mastersoft.velocast.host.ui.viewmodel.DiagnosticsAction
import com.mastersoft.velocast.host.ui.viewmodel.ShizukuActionOutcome
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdvancedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `launch method selection updates config and shizuku action emits url`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        val launcherGateway = FakeHostLauncherGateway(statusGateway.repository)
        val trustGateway = FakeHostTrustGateway()
        val prefsGateway = FakeHostPrefsGateway()
        val vm = AdvancedViewModel(statusGateway, launcherGateway, trustGateway, prefsGateway)

        vm.selectLaunchMethod(AdvancedLaunchChoice.SHIZUKU)
        assertEquals(AdvancedLaunchChoice.SHIZUKU, vm.uiState.value.selectedChoice)
        assertEquals(HostLaunchMethod.SHIZUKU to 27183, launcherGateway.selectedMethods.single())

        launcherGateway.shizukuOutcome = ShizukuActionOutcome.OpenUrl(ShizukuGuidance.DOWNLOAD_URL)
        vm.performShizukuAction()
        assertEquals(AdvancedEvent.OpenUrl(ShizukuGuidance.DOWNLOAD_URL), vm.events.first())
    }

    @Test
    fun `root check toggle auto-start revoke and reset dialogs work`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        val launcherGateway = FakeHostLauncherGateway(statusGateway.repository)
        val trustGateway = FakeHostTrustGateway()
        val prefsGateway = FakeHostPrefsGateway(
            pairedAtEpochMs = 777_000L,
            pairedViewerName = "Pixel 8 Pro"
        )
        val vm = AdvancedViewModel(statusGateway, launcherGateway, trustGateway, prefsGateway)
        assertEquals("Pixel 8 Pro", vm.uiState.value.pairedViewerName)
        assertEquals(777_000L, vm.uiState.value.pairedAtEpochMs)

        vm.checkRootAndRefresh()
        assertEquals(true, vm.uiState.value.hasRootAccess)

        vm.toggleRootAutoStart(true)
        assertTrue(vm.uiState.value.isRootAutoStartEnabled)

        vm.setDialogVisible(AdvancedDialog.REVOKE, true)
        assertTrue(vm.uiState.value.showRevokeConfirm)
        vm.confirmRevokePairedViewer()
        assertFalse(vm.uiState.value.showRevokeConfirm)
        assertFalse(vm.uiState.value.hasPairedViewer)
        assertEquals(null, vm.uiState.value.pairedViewerName)
        assertEquals(1, trustGateway.revokeCalls)
        assertEquals(
            AdvancedEvent.ShowFeedback(messageRes = R.string.advanced_revoked_message),
            vm.events.first()
        )

        vm.setDialogVisible(AdvancedDialog.RESET, true)
        assertTrue(vm.uiState.value.showResetConfirm)
        vm.confirmResetAll()
        assertFalse(vm.uiState.value.showResetConfirm)
        assertEquals(1, trustGateway.resetCalls)
        assertEquals(AdvancedEvent.NavigateToFirstRun, vm.events.first())
    }

    @Test
    fun `diagnostics copy share and clear emit expected events`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        val launcherGateway = FakeHostLauncherGateway(statusGateway.repository)
        val trustGateway = FakeHostTrustGateway()
        val prefsGateway = FakeHostPrefsGateway()
        val vm = AdvancedViewModel(statusGateway, launcherGateway, trustGateway, prefsGateway)

        val entries = vm.uiState.value.logEntries
        assertEquals(1, entries.size)

        vm.onDiagnosticsAction(DiagnosticsAction.Copy(entries))
        val copyEvents = vm.events.take(2).toList()
        assertTrue(copyEvents[0] is AdvancedEvent.CopyText)
        assertTrue((copyEvents[0] as AdvancedEvent.CopyText).text.contains("secret=<redacted>"))
        assertEquals(
            AdvancedEvent.ShowFeedback(messageRes = R.string.advanced_diagnostics_copied),
            copyEvents[1]
        )

        vm.onDiagnosticsAction(DiagnosticsAction.Share(entries))
        assertTrue(vm.events.first() is AdvancedEvent.ShareText)

        vm.onDiagnosticsAction(DiagnosticsAction.Clear)
        assertEquals(1, trustGateway.clearLogsCalls)
        assertTrue(vm.uiState.value.logEntries.isEmpty())
        assertEquals(
            AdvancedEvent.ShowFeedback(messageRes = R.string.advanced_logs_cleared),
            vm.events.first()
        )
    }
}
