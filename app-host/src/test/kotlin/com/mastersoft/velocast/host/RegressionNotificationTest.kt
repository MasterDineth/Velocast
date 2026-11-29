package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RegressionNotificationTest {

    @Test
    fun `initial NeedsAction does not notify as regression`() = runTest {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
        val notifier = FakeRegressionNotifier()
        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = InMemoryHostStatusStore(),
            regressionNotifier = notifier,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        val status = repository.refresh()
        assertEquals(HostReadiness.NEEDS_ATTENTION, status.readiness)
        assertTrue(status.regressedItems.isEmpty())
        assertTrue(notifier.notifications.isEmpty())
    }

    @Test
    fun `wireless debugging switching off triggers single notification until resolved`() = runTest {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        val notifier = FakeRegressionNotifier()
        val store = InMemoryHostStatusStore()
        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = store,
            regressionNotifier = notifier,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        assertEquals(HostReadiness.READY, repository.refresh().readiness)
        assertTrue(notifier.notifications.isEmpty())

        // Regression 1: Wireless debugging turns off
        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] =
            SettingReadResult.Found(0)
        val regressed = repository.refresh()
        assertEquals(setOf(ChecklistItemId.WIRELESS_DEBUGGING), regressed.regressedItems)
        assertEquals(1, notifier.notifications.size)
        assertEquals(
            setOf(ChecklistItemId.WIRELESS_DEBUGGING),
            notifier.notifications.single().newlyRegressed
        )

        // Repeated refresh while still broken must not re-alert
        repository.refresh()
        assertEquals(1, notifier.notifications.size)

        // Regression 2: Wi-Fi disconnects while wireless debugging is still off
        reader.wifiConnected = false
        val twoRegressed = repository.refresh()
        assertEquals(
            setOf(ChecklistItemId.WIRELESS_DEBUGGING, ChecklistItemId.WIFI_CONNECTED),
            twoRegressed.regressedItems
        )
        assertEquals(2, notifier.notifications.size)
        assertEquals(
            setOf(ChecklistItemId.WIFI_CONNECTED),
            notifier.notifications[1].newlyRegressed
        )
        assertEquals(
            setOf(ChecklistItemId.WIRELESS_DEBUGGING, ChecklistItemId.WIFI_CONNECTED),
            notifier.notifications[1].allRegressed
        )

        // Fix both items -> regressedItems clears and notification is cancelled
        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] =
            SettingReadResult.Found(1)
        reader.wifiConnected = true
        val recovered = repository.refresh()
        assertEquals(HostReadiness.READY, recovered.readiness)
        assertTrue(recovered.regressedItems.isEmpty())
        assertEquals(1, notifier.clearCount)
    }

    @Test
    fun `regression detected across repository restart from persisted store`() = runTest {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        val store = InMemoryHostStatusStore()
        val firstRepo = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = store,
            regressionNotifier = FakeRegressionNotifier(),
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        assertEquals(HostReadiness.READY, firstRepo.refresh().readiness)

        // Simulate reboot/restart where wireless debugging turned off
        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
        val notifierAfterRestart = FakeRegressionNotifier()
        val secondRepo = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = store,
            regressionNotifier = notifierAfterRestart,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        val status = secondRepo.refresh()
        assertEquals(
            ItemState.NeedsAction,
            status.checklistStates[ChecklistItemId.WIRELESS_DEBUGGING]
        )
        assertEquals(setOf(ChecklistItemId.WIRELESS_DEBUGGING), status.regressedItems)
        assertEquals(1, notifierAfterRestart.notifications.size)
    }
}
