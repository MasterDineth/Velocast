@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.BuildConfig
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.InMemoryUnlockPinStore
import com.mastersoft.velocast.client.UnlockPinAuthPolicy
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import com.mastersoft.velocast.ui.viewmodel.UnlockSetupDialogState
import com.mastersoft.velocast.ui.viewmodel.ViewerSettingsGateway
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `telemetry defaults to preview with no fabricated measurements and updates when live`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore()
            val gateway = FakeViewerSettingsGateway()
            val vm = SettingsViewModel(store, gateway)
            runCurrent()

            assertFalse(vm.uiState.value.telemetry.isLive)
            assertNull(vm.uiState.value.telemetry.latencyMs)
            assertNull(vm.uiState.value.telemetry.fps)
            assertNull(vm.uiState.value.telemetry.bitrateMbps)
            assertFalse(vm.uiState.value.hudEnabled)

            gateway.mutableTelemetry.value = SettingsTelemetryUi(
                isLive = true,
                latencyMs = 19,
                fps = 60,
                bitrateMbps = 8.2f
            )
            runCurrent()

            assertTrue(vm.uiState.value.telemetry.isLive)
            assertEquals(19, vm.uiState.value.telemetry.latencyMs)
            assertEquals(60, vm.uiState.value.telemetry.fps)
            assertEquals(8.2f, vm.uiState.value.telemetry.bitrateMbps)
        }

    @Test
    fun `quality presets and preference toggles persist via gateway`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore()
            val gateway = FakeViewerSettingsGateway()
            val vm = SettingsViewModel(store, gateway)
            runCurrent()

            vm.onPreferenceAction(SettingsPreferenceAction.SetAutoConnect(false))
            vm.onPreferenceAction(SettingsPreferenceAction.SetKeepOldPhoneAwake(false))
            vm.onPreferenceAction(
                SettingsPreferenceAction.SetQualityPreset(StreamQualityPreset.BALANCED)
            )
            vm.onPreferenceAction(SettingsPreferenceAction.SetHudEnabled(true))
            vm.onPreferenceAction(SettingsPreferenceAction.SetHudShowFps(false))
            vm.onPreferenceAction(SettingsPreferenceAction.SetHudShowLatency(false))
            vm.onPreferenceAction(SettingsPreferenceAction.SetHudShowBitrate(false))
            vm.onPreferenceAction(
                SettingsPreferenceAction.SetHudBitrateUnit(HudBitrateUnit.MB_PER_SEC)
            )
            runCurrent()

            assertFalse(vm.uiState.value.autoConnectEnabled)
            assertFalse(vm.uiState.value.keepOldPhoneAwake)
            assertEquals(StreamQualityPreset.BALANCED, vm.uiState.value.qualityPreset)
            assertTrue(vm.uiState.value.hudEnabled)
            assertFalse(vm.uiState.value.hudShowFps)
            assertFalse(vm.uiState.value.hudShowLatency)
            assertFalse(vm.uiState.value.hudShowBitrate)
            assertEquals(HudBitrateUnit.MB_PER_SEC, vm.uiState.value.hudBitrateUnit)
        }

    @Test
    fun `unlock helper requires warning acknowledgement before PinPad and supports remove`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val pinStore = InMemoryUnlockPinStore()
            val gateway = FakeViewerSettingsGateway(pinStore)
            val vm = SettingsViewModel(store, gateway)
            runCurrent()

            vm.onUnlockAction(SettingsUnlockAction.StartSetup(device.id))
            runCurrent()
            assertTrue(vm.uiState.value.unlockSetupDialog is UnlockSetupDialogState.Warning)

            vm.onUnlockAction(SettingsUnlockAction.ToggleRequireAuth(true))
            vm.onUnlockAction(SettingsUnlockAction.AcknowledgeWarning)
            runCurrent()
            val pinDialog = vm.uiState.value.unlockSetupDialog as UnlockSetupDialogState.PinEntry
            assertTrue(pinDialog.requireUserAuth)

            listOf(2, 5, 8, 0).forEach { digit ->
                vm.onUnlockAction(SettingsUnlockAction.AppendDigit(digit))
            }
            vm.onUnlockAction(SettingsUnlockAction.ConfirmPin)
            runCurrent()

            assertNull(vm.uiState.value.unlockSetupDialog)
            assertTrue(pinStore.hasPin(device.id))
            assertTrue(
                pinStore.getAuthPolicy(device.id) is UnlockPinAuthPolicy.RequireUserAuthentication
            )
            val stored = pinStore.loadPin(device.id)
            assertArrayEquals(charArrayOf('2', '5', '8', '0'), stored)
            stored?.fill('\u0000')

            vm.onUnlockAction(SettingsUnlockAction.RequestRemovePin(device.id))
            vm.onUnlockAction(SettingsUnlockAction.ConfirmRemovePin)
            runCurrent()
            assertFalse(pinStore.hasPin(device.id))
        }

    @Test
    fun `revoke paired device disconnects active session removes PIN and removes device`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val pinStore = InMemoryUnlockPinStore().apply {
                savePin("dev-1", "1234".toCharArray(), securityWarningAcknowledged = true)
            }
            val gateway = FakeViewerSettingsGateway(pinStore)
            val vm = SettingsViewModel(store, gateway)
            runCurrent()

            vm.onRequestRevoke("dev-1")
            vm.onConfirmRevoke()
            runCurrent()

            assertEquals(listOf("dev-1"), gateway.disconnectedDeviceIds)
            assertFalse(pinStore.hasPin("dev-1"))
            assertNull(store.get("dev-1"))
        }

    @Test
    fun `unlock helper save failure resets PinPad dots and shows error on PinEntry`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val delegate = InMemoryUnlockPinStore()
            val failingPinStore = object : UnlockPinStore by delegate {
                override fun savePin(
                    deviceId: String,
                    pinDigits: CharArray,
                    authPolicy: UnlockPinAuthPolicy,
                    securityWarningAcknowledged: Boolean
                ): Unit = throw KeyStoreSecurityException("Keystore unavailable")
            }
            val vm = SettingsViewModel(store, FakeViewerSettingsGateway(failingPinStore))
            runCurrent()

            vm.onUnlockAction(SettingsUnlockAction.StartSetup(device.id))
            vm.onUnlockAction(SettingsUnlockAction.AcknowledgeWarning)
            listOf(1, 2, 3, 4).forEach { digit ->
                vm.onUnlockAction(SettingsUnlockAction.AppendDigit(digit))
            }
            runCurrent()
            val beforeSave = vm.uiState.value.unlockSetupDialog as UnlockSetupDialogState.PinEntry
            assertEquals(4, beforeSave.enteredLength)

            vm.onUnlockAction(SettingsUnlockAction.ConfirmPin)
            runCurrent()

            val afterFailure = vm.uiState.value.unlockSetupDialog as UnlockSetupDialogState.PinEntry
            assertEquals(0, afterFailure.enteredLength)
            assertNotNull(afterFailure.errorRes)
        }

    @Test
    fun `changing quality preset reconfigures active media session live`() =
        runTest(mainDispatcherRule.dispatcher) {
            var presetApplied: StreamQualityPreset? = null
            val delegate = FakeViewerSettingsGateway()
            val gateway = object : ViewerSettingsGateway by delegate {
                override fun setQualityPreset(preset: StreamQualityPreset) {
                    presetApplied = preset
                    delegate.setQualityPreset(preset)
                }
            }
            val vm = SettingsViewModel(InMemoryDeviceStore(), gateway)
            runCurrent()

            vm.onPreferenceAction(
                SettingsPreferenceAction.SetQualityPreset(StreamQualityPreset.MAX)
            )
            runCurrent()

            assertEquals(StreamQualityPreset.MAX, presetApplied)
            assertEquals(StreamQualityPreset.MAX, vm.uiState.value.qualityPreset)
        }

    @Test
    fun `audio forwarding defaults to false and persists toggle changes`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gateway = FakeViewerSettingsGateway()
            val vm = SettingsViewModel(InMemoryDeviceStore(), gateway)
            runCurrent()

            assertFalse(vm.uiState.value.audioForwardingEnabled)

            vm.onPreferenceAction(SettingsPreferenceAction.SetAudioForwardingEnabled(true))
            runCurrent()
            assertTrue(vm.uiState.value.audioForwardingEnabled)
            assertTrue(gateway.mutablePrefs.value.audioForwardingEnabled)

            vm.onPreferenceAction(SettingsPreferenceAction.SetAudioForwardingEnabled(false))
            runCurrent()
            assertFalse(vm.uiState.value.audioForwardingEnabled)
            assertFalse(gateway.mutablePrefs.value.audioForwardingEnabled)
        }

    @Test
    fun `toolbox customization toggles individual actions and resets to defaults`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gateway = FakeViewerSettingsGateway()
            val vm = SettingsViewModel(InMemoryDeviceStore(), gateway)
            runCurrent()

            assertEquals(ToolboxAction.entries.toSet(), vm.uiState.value.enabledToolboxActions)
            assertFalse(vm.uiState.value.toolboxExpanded)

            vm.onPreferenceAction(SettingsPreferenceAction.ToggleToolboxSection)
            runCurrent()
            assertTrue(vm.uiState.value.toolboxExpanded)

            vm.onPreferenceAction(
                SettingsPreferenceAction.SetToolboxActionEnabled(ToolboxAction.Screenshot, false)
            )
            vm.onPreferenceAction(
                SettingsPreferenceAction.SetToolboxActionEnabled(ToolboxAction.VolumeDown, false)
            )
            runCurrent()
            assertFalse(ToolboxAction.Screenshot in vm.uiState.value.enabledToolboxActions)
            assertFalse(ToolboxAction.VolumeDown in vm.uiState.value.enabledToolboxActions)
            assertTrue(ToolboxAction.VolumeUp in vm.uiState.value.enabledToolboxActions)
            assertEquals(
                vm.uiState.value.enabledToolboxActions,
                gateway.mutablePrefs.value.enabledToolboxActions
            )

            vm.onPreferenceAction(
                SettingsPreferenceAction.SetToolboxActionEnabled(ToolboxAction.VolumeDown, true)
            )
            runCurrent()
            assertTrue(ToolboxAction.VolumeDown in vm.uiState.value.enabledToolboxActions)

            vm.onPreferenceAction(SettingsPreferenceAction.ResetToolboxActions)
            runCurrent()
            assertEquals(ToolboxAction.entries.toSet(), vm.uiState.value.enabledToolboxActions)
            assertEquals(
                ToolboxAction.entries.toSet(),
                gateway.mutablePrefs.value.enabledToolboxActions
            )
        }

    @Test
    fun `stream and recording preferences update codec scale bitrate audio and sanitized folder`() =
        runTest(mainDispatcherRule.dispatcher) {
            val gateway = FakeViewerSettingsGateway()
            val vm = SettingsViewModel(InMemoryDeviceStore(), gateway)
            runCurrent()

            assertEquals(StreamCodecPreference.AUTO, vm.uiState.value.streamCodecPreference)
            assertNull(vm.uiState.value.customBitrateMbps)
            assertEquals(1.0f, vm.uiState.value.streamResolutionScale, 0.001f)
            assertTrue(vm.uiState.value.recordingIncludeAudio)
            assertEquals("VeloCast", vm.uiState.value.recordingSubfolder)

            vm.onPreferenceAction(SettingsPreferenceAction.ToggleStreamAndRecordingSection)
            vm.onPreferenceAction(
                SettingsPreferenceAction.SetStreamCodecPreference(StreamCodecPreference.H264)
            )
            vm.onPreferenceAction(SettingsPreferenceAction.SetCustomBitrateMbps(12))
            vm.onPreferenceAction(SettingsPreferenceAction.SetStreamResolutionScale(0.75f))
            vm.onPreferenceAction(SettingsPreferenceAction.SetRecordingIncludeAudio(false))
            vm.onPreferenceAction(
                SettingsPreferenceAction.SetRecordingSubfolder("Movies/../Field Tests")
            )
            runCurrent()

            assertTrue(vm.uiState.value.streamAndRecordingExpanded)
            assertEquals(StreamCodecPreference.H264, vm.uiState.value.streamCodecPreference)
            assertEquals(12, vm.uiState.value.customBitrateMbps)
            assertEquals(0.75f, vm.uiState.value.streamResolutionScale, 0.001f)
            assertFalse(vm.uiState.value.recordingIncludeAudio)
            assertEquals("Field Tests", vm.uiState.value.recordingSubfolder)
        }

    @Test
    fun `primaryPairedDevice picks latest lastSeen and version defaults to BuildConfig`() =
        runTest(mainDispatcherRule.dispatcher) {
            val older = sampleDevice(id = "dev-old", displayName = "Older Pixel", lastSeen = 1_000L)
            val recent = sampleDevice(
                id = "dev-new",
                displayName = "REDMI Note 10 Pro",
                model = "M2101K6G",
                lastSeen = 5_000L
            )
            val store = InMemoryDeviceStore().apply {
                upsert(older)
                upsert(recent)
            }
            val vm = SettingsViewModel(store, FakeViewerSettingsGateway())
            runCurrent()

            assertEquals(BuildConfig.VERSION_NAME, vm.uiState.value.appVersion)
            assertEquals("dev-new", vm.uiState.value.primaryPairedDevice?.id)
            assertEquals("REDMI Note 10 Pro", vm.uiState.value.primaryPairedDevice?.displayName)
        }
}
