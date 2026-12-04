@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.DiagnosticsExporter
import com.mastersoft.velocast.ViewerDiagnosticsSnapshot
import com.mastersoft.velocast.client.DataChannelMode
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.ui.viewmodel.CapabilitySupportStatus
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsEvent
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `exporter always redacts secrets and optionally redacts IPv4 and IPv6 addresses`() {
        val raw = "Connecting to 192.168.1.42 and fe80::1ff:fe23:4567:890a " +
            "with pairing_secret=supersecret123 unlock_pin=9876"

        val withIpRedacted = DiagnosticsExporter.redact(raw, redactIpAddresses = true)
        assertFalse(withIpRedacted.contains("supersecret123"))
        assertFalse(withIpRedacted.contains("9876"))
        assertFalse(withIpRedacted.contains("192.168.1.42"))
        assertFalse(withIpRedacted.contains("fe80::1ff:fe23:4567:890a"))
        assertTrue(withIpRedacted.contains(DiagnosticsExporter.IP_REDACTED_MARKER))

        val withIpKept = DiagnosticsExporter.redact(raw, redactIpAddresses = false)
        assertFalse(withIpKept.contains("supersecret123"))
        assertFalse(withIpKept.contains("9876"))
        assertTrue(withIpKept.contains("192.168.1.42"))
    }

    @Test
    fun `diagnostics viewmodel maps capabilities latency stats and copy share reports`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gateway = FakeViewerDiagnosticsGateway()
            gateway.mutableSnapshot.value = ViewerDiagnosticsSnapshot(
                timeline = listOf(
                    DiagnosticLogEntry(
                        id = "1",
                        timestamp = "12:00:01",
                        level = LogLevel.Info,
                        message = "Connected to 192.168.1.50 secret=abc123"
                    )
                ),
                lastError = SessionError.InjectionDenied("MIUI blocked input"),
                serverCapabilities = mapOf(
                    "virtual_display" to true,
                    "input_injection" to true,
                    "display_power" to false
                ),
                degradedCapabilities = setOf("input_injection"),
                metrics = SessionMetricsSnapshot(
                    medianDecodeUs = 6_000L,
                    medianRenderUs = 2_000L,
                    medianEndToEndUs = 24_000L,
                    p95EndToEndUs = 48_000L,
                    minRttUs = 4_000L,
                    renderedFrames = 120L,
                    droppedFrames = 1L,
                    dataChannelMode = DataChannelMode.ADB_TUNNEL
                )
            )

            val vm = DiagnosticsViewModel(gateway)
            runCurrent()

            val state = vm.uiState.value
            assertEquals(24L, state.latencyStats.medianEndToEndMs)
            assertEquals(48L, state.latencyStats.p95EndToEndMs)
            assertEquals(4L, state.latencyStats.minRttMs)
            assertEquals("ADB_TUNNEL", state.latencyStats.dataChannelLabel)
            assertEquals(
                CapabilitySupportStatus.Unsupported,
                state.capabilities.first { it.name == "display_power" }.status
            )
            assertEquals(
                CapabilitySupportStatus.Degraded,
                state.capabilities.first { it.name == "input_injection" }.status
            )
            assertFalse(state.timeline.first().message.contains("192.168.1.50"))
            assertFalse(state.timeline.first().message.contains("abc123"))

            vm.onCopy(state.timeline)
            runCurrent()
            assertEquals(1, gateway.copiedReports.size)
            assertFalse(gateway.copiedReports.first().contains("192.168.1.50"))
            assertEquals(DiagnosticsEvent.ShowCopiedFeedback, vm.events.first())

            vm.onSetRedactIpAddresses(false)
            runCurrent()
            vm.onShare(vm.uiState.value.timeline)
            assertEquals(1, gateway.sharedReports.size)
            assertTrue(gateway.sharedReports.first().contains("192.168.1.50"))
        }
}
