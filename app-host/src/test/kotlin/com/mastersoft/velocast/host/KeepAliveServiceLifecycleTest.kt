package com.mastersoft.velocast.host

import android.content.pm.ServiceInfo
import android.os.PowerManager
import com.mastersoft.velocast.host.boot.BootClock
import com.mastersoft.velocast.host.keepalive.DeviceThermalBatterySnapshot
import com.mastersoft.velocast.host.keepalive.KeepAliveController
import com.mastersoft.velocast.host.keepalive.KeepAliveForegroundPresenter
import com.mastersoft.velocast.host.keepalive.KeepAliveLockDriver
import com.mastersoft.velocast.host.keepalive.KeepAliveMetricsRecorder
import com.mastersoft.velocast.host.keepalive.KeepAliveNotificationState
import com.mastersoft.velocast.host.keepalive.KeepAliveTelemetrySource
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.ServerProcessState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveServiceLifecycleTest {

    @Test
    fun `holds locks while charging or streaming and releases when unplugged and idle`() {
        val harness = KeepAliveHarness()

        // 1. Charging & idle -> acquires both locks with connectedDevice FGS type.
        harness.snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 85,
            isCharging = true,
            batteryTempTenthsC = 320,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE
        )
        val chargingState = harness.controller.evaluateAndApply(
            HostStatus(readiness = HostReadiness.READY)
        )
        assertTrue(chargingState.running)
        assertTrue(chargingState.locksHeld)
        assertTrue(harness.locks.isWifiLowLatencyHeld)
        assertTrue(harness.locks.isWakeLockHeld)
        assertEquals(KeepAliveNotificationState.CHARGING_READY, chargingState.notificationState)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            harness.presenter.lastForegroundType
        )

        // 2. Unplugged & active session -> keeps locks held under ACTIVE_STREAMING state.
        harness.elapsedMs += 60_000L
        harness.snapshot = harness.snapshot.copy(isCharging = false, batteryPercent = 84)
        val streamingStatus = HostStatus(
            readiness = HostReadiness.READY,
            serverState = ServerProcessState.Running(
                port = 27183,
                method = HostLaunchMethod.ADB_WIFI,
                activeSession = true
            )
        )
        val streamingState = harness.controller.evaluateAndApply(streamingStatus)
        assertTrue(streamingState.locksHeld)
        assertTrue(harness.locks.isWifiLowLatencyHeld)
        assertTrue(harness.locks.isWakeLockHeld)
        assertEquals(KeepAliveNotificationState.ACTIVE_STREAMING, streamingState.notificationState)

        // 3. Unplugged & idle -> releases BOTH locks immediately.
        harness.elapsedMs += 60_000L
        val idleStatus = HostStatus(
            readiness = HostReadiness.READY,
            serverState = ServerProcessState.Stopped
        )
        val idleState = harness.controller.evaluateAndApply(idleStatus)
        assertFalse(idleState.locksHeld)
        assertFalse(harness.locks.isWifiLowLatencyHeld)
        assertFalse(harness.locks.isWakeLockHeld)
        assertEquals(KeepAliveNotificationState.IDLE_STANDBY, idleState.notificationState)
        assertEquals(1, harness.locks.releaseCalls)

        // 4. Plugged back in -> re-acquires locks cleanly.
        harness.elapsedMs += 60_000L
        harness.snapshot = harness.snapshot.copy(isCharging = true, batteryPercent = 85)
        val rechargedState = harness.controller.evaluateAndApply(idleStatus)
        assertTrue(rechargedState.locksHeld)
        assertTrue(harness.locks.isWifiLowLatencyHeld)
        assertTrue(harness.locks.isWakeLockHeld)

        // 5. Service stop -> releases locks and stops foreground.
        harness.controller.onStop()
        assertFalse(harness.controller.state.value.running)
        assertFalse(harness.locks.isWifiLowLatencyHeld)
        assertFalse(harness.locks.isWakeLockHeld)
        assertTrue(harness.presenter.stopped)
    }

    @Test
    fun `explicit session override and attention readiness update notification state`() {
        val harness = KeepAliveHarness()
        harness.snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 50,
            isCharging = false,
            batteryTempTenthsC = 300,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE
        )

        val attentionIdle = harness.controller.evaluateAndApply(
            HostStatus(readiness = HostReadiness.NEEDS_ATTENTION)
        )
        assertEquals(KeepAliveNotificationState.NEEDS_ATTENTION, attentionIdle.notificationState)
        assertFalse(attentionIdle.locksHeld)

        harness.controller.setExplicitSessionActive(true)
        val explicitSession = harness.controller.evaluateAndApply(
            HostStatus(readiness = HostReadiness.NEEDS_ATTENTION)
        )
        assertEquals(KeepAliveNotificationState.ACTIVE_STREAMING, explicitSession.notificationState)
        assertTrue(explicitSession.locksHeld)
        assertEquals(listOf(KeepAliveController.DEFAULT_WAKE_LEASE_MS), harness.locks.acquireLeases)
    }

    @Test
    fun `metrics recorder computes battery delta peak temp throttling and lock hold duration`() {
        val harness = KeepAliveHarness()
        harness.snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 80,
            isCharging = true,
            batteryTempTenthsC = 315,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE
        )
        harness.controller.evaluateAndApply(HostStatus(readiness = HostReadiness.READY))

        harness.elapsedMs += 30 * 60_000L
        harness.snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 92,
            isCharging = true,
            batteryTempTenthsC = 342,
            thermalStatus = PowerManager.THERMAL_STATUS_LIGHT
        )
        harness.controller.evaluateAndApply(HostStatus(readiness = HostReadiness.READY))

        harness.elapsedMs += 30 * 60_000L
        harness.snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 100,
            isCharging = false,
            batteryTempTenthsC = 355,
            thermalStatus = PowerManager.THERMAL_STATUS_MODERATE
        )
        harness.controller.evaluateAndApply(HostStatus(readiness = HostReadiness.READY))

        val summary = harness.metrics.summarize()
        assertEquals(3, summary.sampleCount)
        assertEquals(60 * 60_000L, summary.durationMs)
        assertEquals(80, summary.startBatteryPercent)
        assertEquals(100, summary.endBatteryPercent)
        assertEquals(20, summary.batteryDeltaPercent)
        assertEquals(355, summary.peakBatteryTempTenthsC)
        assertEquals(PowerManager.THERMAL_STATUS_MODERATE, summary.maxThermalStatus)
        assertEquals(1, summary.throttledSampleCount)
        assertEquals(60 * 60_000L, summary.locksHeldDurationMs)
    }

    private class KeepAliveHarness {
        var elapsedMs = 10_000L
        var snapshot = DeviceThermalBatterySnapshot(
            batteryPercent = 80,
            isCharging = false,
            batteryTempTenthsC = 300,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE
        )
        val locks = FakeLockDriver()
        val presenter = FakeForegroundPresenter()
        val metrics = KeepAliveMetricsRecorder()
        val controller = KeepAliveController(
            lockDriver = locks,
            telemetrySource = object : KeepAliveTelemetrySource {
                override fun readSnapshot(): DeviceThermalBatterySnapshot = snapshot
            },
            presenter = presenter,
            metricsRecorder = metrics,
            clock = object : BootClock {
                override fun elapsedRealtimeMs(): Long = elapsedMs

                override fun currentTimeEpochMs(): Long = 1_700_000_000_000L + elapsedMs
            }
        )
    }

    private class FakeLockDriver : KeepAliveLockDriver {
        override var isWifiLowLatencyHeld: Boolean = false
            private set
        override var isWakeLockHeld: Boolean = false
            private set
        val acquireLeases = mutableListOf<Long>()
        var releaseCalls = 0

        override fun acquireLocks(wakeLeaseMs: Long) {
            isWifiLowLatencyHeld = true
            isWakeLockHeld = true
            acquireLeases += wakeLeaseMs
        }

        override fun releaseLocks() {
            isWifiLowLatencyHeld = false
            isWakeLockHeld = false
            releaseCalls += 1
        }
    }

    private class FakeForegroundPresenter : KeepAliveForegroundPresenter {
        var lastState: KeepAliveNotificationState? = null
        var lastForegroundType: Int? = null
        var stopped = false

        override fun startOrUpdateForeground(
            state: KeepAliveNotificationState,
            foregroundServiceType: Int
        ) {
            stopped = false
            lastState = state
            lastForegroundType = foregroundServiceType
        }

        override fun stopForegroundService() {
            stopped = true
        }
    }
}
