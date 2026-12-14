package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.checklist.BatterySnapshot
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.status.ServerProcessState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChecklistEngineAndStatusTest {

    @Test
    fun `computeReadiness distinguishes READY NEEDS_ATTENTION and UNKNOWN`() {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        val readySnapshot = engine.evaluateAll(nowEpochMs = 1_000L)
        assertEquals(HostReadiness.READY, engine.computeReadiness(readySnapshot.states))
        assertNull(engine.nextActionableItem(readySnapshot))

        reader.wifiConnected = null
        val unknownSnapshot = engine.evaluateAll(nowEpochMs = 2_000L)
        assertEquals(HostReadiness.UNKNOWN, engine.computeReadiness(unknownSnapshot.states))
        assertEquals(
            ChecklistItemId.WIFI_CONNECTED,
            engine.nextActionableItem(unknownSnapshot)?.id
        )

        reader.wifiConnected = false
        val attentionSnapshot = engine.evaluateAll(nowEpochMs = 3_000L)
        assertEquals(
            HostReadiness.NEEDS_ATTENTION,
            engine.computeReadiness(attentionSnapshot.states)
        )
        assertEquals(
            ChecklistItemId.WIFI_CONNECTED,
            engine.nextActionableItem(attentionSnapshot)?.id
        )
    }

    @Test
    fun `optional items do not prevent READY status`() {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        reader.batteryState = BatterySnapshot(levelPercent = 40, isCharging = false)
        reader.optionalLauncher =
            com.mastersoft.velocast.host.checklist.OptionalLauncherAvailability.NONE
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        val snapshot = engine.evaluateAll()
        assertEquals(ItemState.Optional, snapshot.states[ChecklistItemId.CHARGING_STATE])
        assertEquals(
            ItemState.Optional,
            snapshot.states[ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE]
        )
        assertEquals(HostReadiness.READY, engine.computeReadiness(snapshot.states))
    }

    @Test
    fun `repository exposes persisted status immediately before refresh`() {
        val persisted = HostStatus(
            readiness = HostReadiness.READY,
            checklistStates = ChecklistItemId.entries.associateWith { ItemState.Done },
            regressedItems = emptySet(),
            address = "192.168.10.22",
            port = 27183,
            method = HostLaunchMethod.SHIZUKU,
            lastSessionEpochMs = 123_456L,
            batteryPercent = 88,
            isCharging = true,
            updatedAtEpochMs = 120_000L
        )
        val store = InMemoryHostStatusStore(persisted)
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val repository = HostStatusRepository(
            engine = engine,
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = store,
            regressionNotifier = FakeRegressionNotifier(),
            ioDispatcher = UnconfinedTestDispatcher()
        )

        val initial = repository.status.value
        assertEquals(HostReadiness.READY, initial.readiness)
        assertEquals("192.168.10.22", initial.address)
        assertEquals(HostLaunchMethod.SHIZUKU, initial.method)
        assertEquals(123_456L, initial.lastSessionEpochMs)
        assertEquals(88, initial.batteryPercent)
        assertEquals(true, initial.isCharging)
    }

    @Test
    fun `repository refresh aggregates server battery network and persists`() = runTest {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        reader.batteryState = BatterySnapshot(levelPercent = 67, isCharging = true)
        reader.localWifiIp = "10.0.0.15"

        val statusClient = FakeServerStatusClient(
            ServerProcessState.Running(
                port = 27185,
                method = HostLaunchMethod.ROOT,
                activeSession = true,
                pid = 4321
            )
        )
        val store = InMemoryHostStatusStore()
        var nowMs = 50_000L
        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = statusClient,
            statusStore = store,
            regressionNotifier = FakeRegressionNotifier(),
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        repository.updateConfig(port = 27185, method = HostLaunchMethod.ADB_WIFI)
        repository.recordSessionConnected(epochMs = 45_000L)
        nowMs = 60_000L

        val refreshed = repository.refresh()
        assertEquals(HostReadiness.READY, refreshed.readiness)
        assertEquals("10.0.0.15", refreshed.address)
        assertEquals(27185, refreshed.port)
        assertEquals(HostLaunchMethod.ROOT, refreshed.method)
        assertEquals(60_000L, refreshed.lastSessionEpochMs)
        assertEquals(67, refreshed.batteryPercent)
        assertEquals(true, refreshed.isCharging)
        assertEquals(60_000L, refreshed.updatedAtEpochMs)
        assertEquals(listOf(27185), statusClient.queriedPorts)
        assertEquals(refreshed, store.load())
    }

    @Test
    fun `refresh updates lastSessionEpochMs only when server reports activeSession`() = runTest {
        val reader = FakeSettingsReader().apply { configureAllReady() }
        val statusClient = FakeServerStatusClient(
            ServerProcessState.Running(
                port = 41234,
                method = HostLaunchMethod.ADB_WIFI,
                activeSession = true,
                pid = 777
            )
        )
        var nowMs = 100_000L
        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = statusClient,
            statusStore = InMemoryHostStatusStore(),
            regressionNotifier = FakeRegressionNotifier(),
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        assertNull(repository.status.value.lastSessionEpochMs)
        val activeRefresh = repository.refresh()
        assertEquals(100_000L, activeRefresh.lastSessionEpochMs)

        // Idle running server must retain previous lastSessionEpochMs.
        nowMs = 150_000L
        statusClient.nextState = ServerProcessState.Running(
            port = 41234,
            method = HostLaunchMethod.ADB_WIFI,
            activeSession = false,
            pid = 777
        )
        val idleRefresh = repository.refresh()
        assertEquals(100_000L, idleRefresh.lastSessionEpochMs)

        // Stopped server must also retain previous lastSessionEpochMs.
        nowMs = 200_000L
        statusClient.nextState = ServerProcessState.Stopped
        val stoppedRefresh = repository.refresh()
        assertEquals(100_000L, stoppedRefresh.lastSessionEpochMs)
    }

    @Test
    fun `fixItem applies repair and refreshes StateFlow`() = runTest {
        val reader = FakeSettingsReader()
        reader.configureAllReady()
        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
        val store = InMemoryHostStatusStore()
        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = store,
            regressionNotifier = FakeRegressionNotifier(),
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        val before = repository.refresh()
        assertEquals(HostReadiness.NEEDS_ATTENTION, before.readiness)

        val fixResult = repository.fixItem(ChecklistItemId.WIRELESS_DEBUGGING)
        assertEquals(FixResult.Fixed, fixResult)
        assertEquals(HostReadiness.READY, repository.status.value.readiness)
        assertEquals(
            ItemState.Done,
            repository.status.value.checklistStates[ChecklistItemId.WIRELESS_DEBUGGING]
        )
    }
}
